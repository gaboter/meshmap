package app.meshmap.location

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.view.Display
import android.view.Surface
import android.hardware.display.DisplayManager

/** Направление, в котором повёрнут телефон. Поправку от магнитного севера к истинному вносит сам. */
internal class Compass(
    context: Context,
    private val handler: Handler,
    private val onHeading: (Double) -> Unit,
) : SensorEventListener {

    private val sensors = context.getSystemService(SensorManager::class.java)
    private val displays = context.getSystemService(DisplayManager::class.java)
    private val sensor = sensors.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

    private val rotation = FloatArray(9)
    private val remapped = FloatArray(9)
    private val angles = FloatArray(3)
    private var declination = 0f
    private var running = false

    fun setRunning(value: Boolean) {
        if (running == value) return
        running = value
        if (value) {
            sensor?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_UI, handler) }
        } else {
            sensors.unregisterListener(this)
        }
    }

    fun moveTo(fix: GpsFix) {
        declination = GeomagneticField(fix.lat.toFloat(), fix.lon.toFloat(), 0f, fix.gpsTimeMs).declination
    }

    override fun onSensorChanged(event: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(rotation, event.values)
        val (x, y) = screenAxes()
        SensorManager.remapCoordinateSystem(rotation, x, y, remapped)
        SensorManager.getOrientation(remapped, angles)
        onHeading((Math.toDegrees(angles[0].toDouble()) + declination).mod(360.0))
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit

    private fun screenAxes(): Pair<Int, Int> = when (displays.getDisplay(Display.DEFAULT_DISPLAY)?.rotation) {
        Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
        Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
        Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
        else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
    }
}
