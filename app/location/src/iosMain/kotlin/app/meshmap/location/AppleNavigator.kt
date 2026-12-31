@file:OptIn(ExperimentalForeignApi::class)

package app.meshmap.location

import app.meshmap.engine.Place
import app.meshmap.geo.Course
import app.meshmap.geo.Gaze
import app.meshmap.geo.Pose
import app.meshmap.geo.turnBetween
import app.meshmap.journal.Journal
import app.meshmap.journal.Part
import app.meshmap.journal.info
import app.meshmap.journal.warn
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.Path
import platform.CoreLocation.CLAccuracyAuthorization
import platform.CoreLocation.CLActivityTypeFitness
import platform.CoreLocation.CLLocation
import platform.CoreLocation.CLLocationManager
import platform.CoreLocation.CLLocationManagerDelegateProtocol
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedAlways
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedWhenInUse
import platform.CoreLocation.kCLDistanceFilterNone
import platform.CoreLocation.kCLErrorLocationUnknown
import platform.CoreLocation.kCLLocationAccuracyBest
import platform.Foundation.NSError
import platform.Foundation.NSProcessInfo
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.timeIntervalSinceNow
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationState
import platform.darwin.NSObject

/**
 * Место по спутникам, а направление взгляда по положению телефона.
 *
 * Пока GPS работает, iOS не усыпляет приложение с погашенным экраном. Начать заново из фона она
 * не разрешит, поэтому до [stop] приёмник работает, даже если мест от него нет.
 *
 * [folder]: здесь хранится последнее место.
 */
public class AppleNavigator(folder: Path, private val journal: Journal) : Navigator {

    /** Все изменяемые поля ниже трогает только главный поток: в нём отвечает и система. */
    private val scope: CoroutineScope = MainScope()

    /** Система держит его слабой ссылкой, поэтому хранить его должны мы. */
    private val answers = Answers()
    private val manager by lazy(LazyThreadSafetyMode.NONE, ::createManager)
    private val compass = Compass(::onPose)
    private val gaze = Gaze()
    private val course = Course()
    private val lastPlace = LastPlace(folder / "last-place")

    private var wanted = false
    private var running = false
    private var watched = false

    /** Включён ли GPS во всём телефоне. */
    private var enabled = true
    private var lastFixAt = 0L
    private var savedAt = 0L

    /** Когда система в последний раз что-нибудь прислала, хотя бы негодное место. */
    private var lastSignAt = 0L
    private var expiry: Job? = null
    private var watchdog: Job? = null

    private val stateFlow = MutableStateFlow<GpsState>(GpsState.Searching(null))

    /** Старое место лучше пустой карты: пока спутники не найдены, показываем его. */
    private val fixFlow = MutableStateFlow(lastPlace.read())
    private val headingFlow = MutableStateFlow<Double?>(null)

    override val state: StateFlow<GpsState> = stateFlow
    override val fix: StateFlow<GpsFix?> = fixFlow
    override val heading: StateFlow<Double?> = headingFlow

    init {
        refresh()
    }

    override fun start(): Unit = onMain {
        wanted = true
        update()
    }

    override fun stop(): Unit = onMain {
        wanted = false
        update()
    }

    override fun setWatched(watched: Boolean): Unit = onMain {
        this.watched = watched
        runCompass()
    }

    override fun refresh() {
        scope.launch {
            // Система просит не спрашивать об этом в главном потоке: ответ может задержаться.
            enabled = withContext(Dispatchers.Default) { CLLocationManager.locationServicesEnabled() }
            update()
            resubscribeIfSilent(SHORT_SILENCE_MS)
        }
    }

    private fun createManager() = CLLocationManager().apply {
        delegate = answers
        desiredAccuracy = kCLLocationAccuracyBest
        distanceFilter = kCLDistanceFilterNone
        activityType = CLActivityTypeFitness
        pausesLocationUpdatesAutomatically = false
        allowsBackgroundLocationUpdates = true
        showsBackgroundLocationIndicator = true
    }

    private fun update() {
        val shouldRun = wanted && isAllowed()
        if (shouldRun != running) {
            running = shouldRun
            watchdog?.cancel()
            if (shouldRun) {
                lastSignAt = uptimeMs()
                manager.startUpdatingLocation()
                watchdog = scope.launch { watch() }
            } else {
                manager.stopUpdatingLocation()
            }
        }
        runCompass()
        publishState()
    }

    /** Мой взгляд виден только мне, поэтому без карты на экране компас батарею не тратит. */
    private fun runCompass() = compass.run(running && watched)

    private suspend fun watch() {
        while (scope.isActive) {
            delay(LONG_SILENCE_MS)
            resubscribeIfSilent(LONG_SILENCE_MS)
            if (!isFixFresh()) journal.info(Part.Gps, "search", "Ищем спутники")
        }
    }

    /** Из фона подписаться заново нельзя, а выключенный GPS усыпил бы приложение. */
    private fun resubscribeIfSilent(silenceMs: Long) {
        val silence = uptimeMs() - lastSignAt
        if (!running || !enabled || silence < silenceMs) return
        if (UIApplication.sharedApplication.applicationState == UIApplicationState.UIApplicationStateBackground) return
        journal.warn(Part.Gps, "silent", "Приёмник молчит, подписываемся заново", "seconds" to silence / 1000)
        lastSignAt = uptimeMs()
        manager.stopUpdatingLocation()
        manager.startUpdatingLocation()
    }

    /**
     * Первым iOS отдаёт место из памяти, а без спутников прикидывает его по вышкам и Wi-Fi.
     * Ни то, ни другое найденным местом не считаем.
     */
    private fun onLocation(location: CLLocation) {
        lastSignAt = uptimeMs()
        // Истинный север компас узнаёт по месту, и раньше он мог не запуститься.
        runCompass()
        if (!isPrecise() || location.horizontalAccuracy !in 0.0..COARSE_M) return
        if (-location.timestamp.timeIntervalSinceNow > STALE_S) takeNewer(location.toFix()) else onFix(location.toFix())
    }

    /** Пока приложение было закрыто, спутники могла искать другая программа. */
    private fun takeNewer(known: GpsFix) {
        if (lastFixAt == 0L && known.gpsTimeMs > (fixFlow.value?.gpsTimeMs ?: 0)) fixFlow.value = known
    }

    private fun onFix(raw: GpsFix) {
        val next = raw.copy(course = course.moved(Place(raw.lat, raw.lon), raw.accuracy, raw.isWalking))
        lastFixAt = uptimeMs()
        // Без компаса и с погашенным экраном считаем, что человек смотрит туда, куда идёт.
        if (compass.isSilent && next.isWalking) look(next.course)
        setState(GpsState.Found(null, next.accuracy))
        fixFlow.value = next
        if (savedAt == 0L || lastFixAt - savedAt >= SAVE_EVERY_MS) {
            lastPlace.save(next)
            savedAt = lastFixAt
        }
        expiry?.cancel()
        expiry = scope.launch {
            delay(FIX_LIFETIME_MS)
            publishState()
        }
    }

    private fun onPose(pose: Pose, seconds: Double) {
        val course = fixFlow.value?.takeIf { isFixFresh() && it.isWalking }?.course
        look(gaze.turned(pose, seconds, declination = 0.0, course))
    }

    /** Даже у неподвижного телефона показания дрожат, и карта из-за этого рисовалась бы без остановки. */
    private fun look(next: Double?) {
        val turned = next != null && headingFlow.value.let { it == null || turnBetween(it, next) >= MIN_TURN }
        if (turned) headingFlow.value = next
    }

    private fun publishState() {
        val accuracy = fixFlow.value?.accuracy
        setState(when {
            !enabled -> GpsState.Off
            // С приблизительным местом, как и на Android, отряд игрока не найдёт.
            !isAllowed() || !isPrecise() -> GpsState.Denied
            accuracy == null || !isFixFresh() -> GpsState.Searching(null)
            else -> GpsState.Found(null, accuracy)
        })
    }

    /** В журнал попадают только перемены: нашли место, потеряли, выключили. */
    private fun setState(next: GpsState) {
        if (next::class != stateFlow.value::class) journal.info(Part.Gps, "state", "GPS: ${next::class.simpleName}")
        stateFlow.value = next
    }

    private fun isFixFresh() = lastFixAt != 0L && uptimeMs() - lastFixAt < FIX_LIFETIME_MS

    private fun isAllowed() =
        manager.authorizationStatus.let { it == kCLAuthorizationStatusAuthorizedWhenInUse || it == kCLAuthorizationStatusAuthorizedAlways }

    private fun isPrecise() = manager.accuracyAuthorization == CLAccuracyAuthorization.CLAccuracyAuthorizationFullAccuracy

    private fun onMain(work: () -> Unit) {
        scope.launch { work() }
    }

    private fun uptimeMs() = (NSProcessInfo.processInfo.systemUptime * 1000).toLong()

    private val GpsFix.isWalking get() = speed >= WALKING_SPEED

    private fun CLLocation.toFix() = coordinate.useContents {
        GpsFix(
            lat = latitude,
            lon = longitude,
            accuracy = horizontalAccuracy,
            // Меньше нуля, когда iOS скорость не знает.
            speed = speed.coerceAtLeast(0.0),
            course = null,
            gpsTimeMs = (timestamp.timeIntervalSince1970 * 1000).toLong(),
        )
    }

    private inner class Answers : NSObject(), CLLocationManagerDelegateProtocol {
        override fun locationManager(manager: CLLocationManager, didUpdateLocations: List<*>) {
            (didUpdateLocations.lastOrNull() as? CLLocation)?.let(::onLocation)
        }

        /** Приходит и сразу после создания, и когда GPS выключают во всём телефоне. */
        override fun locationManagerDidChangeAuthorization(manager: CLLocationManager) = refresh()

        override fun locationManager(manager: CLLocationManager, didFailWithError: NSError) {
            // Места пока нет, iOS ищет дальше сама.
            if (didFailWithError.code == kCLErrorLocationUnknown) return
            journal.warn(Part.Gps, "failed", "GPS не работает", "code" to didFailWithError.code)
            refresh()
        }
    }

    private companion object {
        const val FIX_LIFETIME_MS = 15_000L
        const val SAVE_EVERY_MS = 10_000L
        const val SHORT_SILENCE_MS = 5_000L
        const val LONG_SILENCE_MS = 60_000L

        /** Место старше этого взято из памяти. */
        const val STALE_S = 5.0

        /** Грубее спутники почти не ошибаются, а вышки почти всегда. */
        const val COARSE_M = 100.0

        /** Около 3 км/ч. Медленнее шаги не отличить от дрожания места. */
        const val WALKING_SPEED = 0.83

        /** Меньший поворот на карте не заметить, градусы. */
        const val MIN_TURN = 1.0
    }
}
