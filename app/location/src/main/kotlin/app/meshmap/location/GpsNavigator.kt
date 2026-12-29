@file:SuppressLint("MissingPermission")

package app.meshmap.location

import android.Manifest.permission
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import app.meshmap.engine.Place
import app.meshmap.geo.Course
import app.meshmap.geo.Gaze
import app.meshmap.geo.Pose
import app.meshmap.geo.turnBetween
import app.meshmap.journal.Journal
import app.meshmap.journal.Part
import app.meshmap.journal.info
import app.meshmap.journal.warn
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow

/** Место по спутникам, а направление взгляда по положению телефона. */
class GpsNavigator(private val context: Context, private val journal: Journal) : Navigator {

    /** Все изменяемые поля ниже трогает только этот поток. */
    private val handler = Handler(HandlerThread("meshmap-gps").apply { start() }.looper)
    private val manager = context.getSystemService(LocationManager::class.java)
    private val compass = Compass(context, handler, ::onPose)
    private val gaze = Gaze()
    private val course = Course()
    private val lastPlace = LastPlace(File(context.filesDir, "last-place"))

    private var wanted = false
    private var running = false
    private var watched = false
    private var declination = 0.0
    private var satellites = 0

    /** Сколько спутников слышно и сила лучшего сигнала. Под открытым небом обычно 35–45 дБ·Гц. */
    private var heard = 0
    private var signal = 0
    private var lastFixAt = 0L
    private var savedAt = 0L

    /** Когда приёмник в последний раз что-нибудь прислал, хотя бы список спутников без места. */
    private var lastSignAt = 0L

    override val state = MutableStateFlow<GpsState>(GpsState.Searching(0))

    /** Старое место лучше пустой карты: пока спутники не найдены, показываем его. */
    override val fix = MutableStateFlow(lastPlace.read())
    override val heading = MutableStateFlow<Double?>(null)

    private val expiry = Runnable { publishState() }
    private val watchdog = object : Runnable {
        override fun run() {
            resubscribeIfSilent(LONG_SILENCE_MS)
            if (!isFixFresh()) reportSearch()
            handler.postDelayed(this, LONG_SILENCE_MS)
        }
    }

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) = onFix(location)
        override fun onProviderEnabled(provider: String) = publishState()
        override fun onProviderDisabled(provider: String) = publishState()

        @Deprecated("Вызывается до Android 10, без этого метода приложение там упадёт")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
    }

    private val constellation = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            lastSignAt = SystemClock.elapsedRealtime()
            val all = 0 until status.satelliteCount
            val used = all.count(status::usedInFix)
            heard = all.count { status.getCn0DbHz(it) > 0 }
            signal = all.maxOfOrNull(status::getCn0DbHz)?.toInt() ?: 0
            // Android 9 между местами присылает и пустые отчёты. Пока место свежее, им не верим.
            if (used > 0 || !isFixFresh()) satellites = used
            publishState()
        }
    }

    init {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh()
        }
        val filter = IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION)
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        refresh()
    }

    override fun start() = onGpsThread {
        wanted = true
        update()
    }

    override fun stop() = onGpsThread {
        wanted = false
        update()
    }

    override fun setWatched(watched: Boolean) = onGpsThread {
        this.watched = watched
        runCompass()
    }

    override fun refresh() = onGpsThread {
        update()
        resubscribeIfSilent(SHORT_SILENCE_MS)
    }

    private fun update() {
        val shouldRun = wanted && isAllowed()
        if (shouldRun != running) {
            running = shouldRun
            handler.removeCallbacks(watchdog)
            if (shouldRun) {
                subscribe()
                handler.postDelayed(watchdog, LONG_SILENCE_MS)
            } else {
                unsubscribe()
            }
        }
        runCompass()
        publishState()
    }

    /** Компас работает и в кармане: оттуда о моём взгляде узнают остальные. */
    private fun runCompass() = compass.run(
        when {
            !running -> null
            watched -> Compass.Pace.Smooth
            else -> Compass.Pace.Sparing
        },
    )

    /**
     * Система умеет отказать в подписке молча. MIUI так делает, если приложение запустилось
     * при погашенном экране. Работающий приёмник отчитывается каждую секунду, даже не видя
     * спутников, поэтому долгая тишина значит, что подписки нет.
     */
    private fun resubscribeIfSilent(silenceMs: Long) {
        if (!running || !LocationManagerCompat.isLocationEnabled(manager)) return
        if (SystemClock.elapsedRealtime() - lastSignAt < silenceMs) return
        journal.warn(
            Part.Gps, "silent", "Приёмник молчит, подписываемся заново",
            "seconds" to (SystemClock.elapsedRealtime() - lastSignAt) / 1000,
        )
        unsubscribe()
        subscribe()
    }

    private fun subscribe() {
        lastSignAt = SystemClock.elapsedRealtime()
        if (LocationManager.GPS_PROVIDER !in manager.allProviders) return
        manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, UPDATE_EVERY_MS, 0f, listener, handler.looper)
        manager.registerGnssStatusCallback(constellation, handler)
        if (lastFixAt == 0L) takeNewerFromSystem()
    }

    /** Пока приложение было закрыто, спутники могла искать другая программа. */
    private fun takeNewerFromSystem() {
        val known = manager.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.toFix() ?: return
        if (known.gpsTimeMs > (fix.value?.gpsTimeMs ?: 0)) fix.value = known
    }

    private fun unsubscribe() {
        manager.removeUpdates(listener)
        manager.unregisterGnssStatusCallback(constellation)
        satellites = 0
    }

    private fun onFix(location: Location) {
        val next = location.toFix().let { it.copy(course = course.moved(Place(it.lat, it.lon), it.accuracy, it.isWalking)) }
        lastFixAt = SystemClock.elapsedRealtime()
        lastSignAt = lastFixAt
        declination = GeomagneticField(next.lat.toFloat(), next.lon.toFloat(), 0f, next.gpsTimeMs).declination.toDouble()
        // Без компаса остаётся считать, что человек смотрит туда, куда идёт.
        if (compass.isSilent && next.isWalking) look(next.course)
        setState(GpsState.Found(satellites, next.accuracy))
        fix.value = next
        if (savedAt == 0L || lastFixAt - savedAt >= SAVE_EVERY_MS) {
            lastPlace.save(next)
            savedAt = lastFixAt
        }
        handler.removeCallbacks(expiry)
        handler.postDelayed(expiry, FIX_LIFETIME_MS)
    }

    private fun onPose(pose: Pose, seconds: Double) {
        val course = fix.value?.takeIf { isFixFresh() && it.isWalking }?.course
        look(gaze.turned(pose, seconds, declination, watched, course))
    }

    /** Даже у неподвижного телефона показания дрожат, и карта из-за этого рисовалась бы без остановки. */
    private fun look(next: Double?) {
        val turned = next != null && heading.value.let { it == null || turnBetween(it, next) >= MIN_TURN }
        if (turned) heading.value = next
    }

    private fun publishState() {
        val accuracy = fix.value?.accuracy
        setState(when {
            !isAllowed() -> GpsState.Denied
            !LocationManagerCompat.isLocationEnabled(manager) -> GpsState.Off
            accuracy == null || !isFixFresh() -> GpsState.Searching(satellites)
            else -> GpsState.Found(satellites, accuracy)
        })
    }

    /** В журнал попадают только перемены: нашли место, потеряли, выключили. */
    private fun setState(next: GpsState) {
        if (next::class != state.value::class) {
            val seen = when (next) {
                is GpsState.Searching -> next.satellites
                is GpsState.Found -> next.satellites
                GpsState.Off, GpsState.Denied -> 0
            }
            journal.info(Part.Gps, "state", "GPS: ${next::class.simpleName}", "satellites" to seen)
        }
        state.value = next
    }

    /** По этой записи видно, почему места нет: не слышно спутников совсем или сигнал слишком слабый. */
    private fun reportSearch() =
        journal.info(Part.Gps, "search", "Ищем спутники", "heard" to heard, "signal" to signal)

    private fun isFixFresh() = lastFixAt != 0L && SystemClock.elapsedRealtime() - lastFixAt < FIX_LIFETIME_MS

    private fun isAllowed() =
        ContextCompat.checkSelfPermission(context, permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun onGpsThread(work: () -> Unit) {
        handler.post(work)
    }

    private val GpsFix.isWalking get() = speed >= WALKING_SPEED

    private fun Location.toFix() = GpsFix(
        lat = latitude,
        lon = longitude,
        accuracy = accuracy.toDouble(),
        speed = if (hasSpeed()) speed.toDouble() else 0.0,
        course = null,
        gpsTimeMs = time,
    )

    private companion object {
        const val UPDATE_EVERY_MS = 1_000L
        const val FIX_LIFETIME_MS = 15_000L
        const val SAVE_EVERY_MS = 10_000L
        const val SHORT_SILENCE_MS = 5_000L
        const val LONG_SILENCE_MS = 60_000L

        /** Около 3 км/ч. Медленнее шаги не отличить от дрожания места. */
        const val WALKING_SPEED = 0.83

        /** Меньший поворот на карте не заметить, градусы. */
        const val MIN_TURN = 1.0
    }
}
