package app.meshmap.location

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.SystemClock
import android.view.Display
import android.view.Surface
import app.meshmap.geo.Pose

/** Рассказывает, как телефон повёрнут в пространстве. */
internal class Compass(
    context: Context,
    private val handler: Handler,
    /** Новое положение и сколько секунд прошло с прошлого. */
    private val onPose: (Pose, seconds: Double) -> Unit,
) : SensorEventListener {

    enum class Pace(val periodUs: Int) {
        /** Карта на экране, стрелка должна идти за телефоном плавно. */
        Smooth(60_000),

        /** Телефон убран. Человек не успевает развернуться между двумя показаниями, а батарея целее. */
        Sparing(200_000),
    }

    private val sensors = context.getSystemService(SensorManager::class.java)
    private val displays = context.getSystemService(DisplayManager::class.java)
    private val sensor = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

    private var pace: Pace? = null
    private var measuredNs = 0L
    private var heardAt: Long? = null

    /** Датчика нет, или система перестала его слушать. */
    val isSilent get() = heardAt.let { it == null || SystemClock.elapsedRealtime() - it > SILENCE_MS }

    /** `null`: компас не нужен. */
    fun run(next: Pace?) {
        if (pace == next || sensor == null) return
        pace = next
        sensors.unregisterListener(this)
        if (next != null) sensors.registerListener(this, sensor, next.periodUs, handler)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val rotation = FloatArray(9).also { SensorManager.getRotationMatrixFromVector(it, event.values) }
        val seconds = (event.timestamp - measuredNs) / 1e9
        measuredNs = event.timestamp
        heardAt = SystemClock.elapsedRealtime()
        onPose(Pose(rotation, imageTop(displays.getDisplay(Display.DEFAULT_DISPLAY)?.rotation)), seconds)
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit

    private companion object {
        const val SILENCE_MS = 3_000L
    }
}

/** У какого края телефона верх картинки. Когда телефон кладут набок влево, [Surface.ROTATION_90], вверху оказывается его правый край. */
internal fun imageTop(rotation: Int?): Pose.Edge = when (rotation) {
    Surface.ROTATION_90 -> Pose.Edge.Right
    Surface.ROTATION_180 -> Pose.Edge.Bottom
    Surface.ROTATION_270 -> Pose.Edge.Left
    else -> Pose.Edge.Top
}
