package app.meshmap.android

import android.Manifest.permission
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.meshmap.bluetooth.BleRadio
import app.meshmap.feature.game.DeviceControls

/** Показывает системные вопросы: разрешения, включение Bluetooth и GPS. */
class SystemControls(private val activity: ComponentActivity, private val onChanged: () -> Unit) : DeviceControls {

    override var worksInBackground by mutableStateOf(true)
        private set

    private val power by lazy { activity.getSystemService(PowerManager::class.java) }

    private val turnOn = activity.registerForActivityResult(StartActivityForResult()) { onChanged() }

    /** Запрос после нажатия на кнопку. Если Android молча отказал, ведём в настройки приложения. */
    private val askOnTap = activity.registerForActivityResult(RequestMultiplePermissions()) { answers ->
        onChanged()
        val refusedForGood = answers.any { (name, allowed) ->
            !allowed && name in ESSENTIAL && !activity.shouldShowRequestPermissionRationale(name)
        }
        if (refusedForGood) openAppSettings()
    }

    private val askOnStart = activity.registerForActivityResult(RequestMultiplePermissions()) {
        onChanged()
        askForBackgroundOnce()
    }

    init {
        // Ответить системе игрок мог и в её настройках, пока приложение было в стороне.
        activity.lifecycle.addObserver(LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) worksInBackground = isUnrestricted()
        })
    }

    override fun enableBluetooth() {
        val missing = BleRadio.requiredPermissions.filterNot(::isGranted)
        if (missing.isNotEmpty()) {
            askOnTap.launch(missing.toTypedArray())
        } else {
            turnOn.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        }
    }

    override fun enableGps() {
        val manager = activity.getSystemService(LocationManager::class.java)
        when {
            !isGranted(permission.ACCESS_FINE_LOCATION) -> askOnTap.launch(LOCATION)
            !LocationManagerCompat.isLocationEnabled(manager) ->
                turnOn.launch(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        }
    }

    override fun prepare(withBluetooth: Boolean) {
        val wanted = buildList {
            addAll(LOCATION)
            if (withBluetooth) {
                addAll(BleRadio.requiredPermissions)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(permission.POST_NOTIFICATIONS)
            }
        }
        val missing = wanted.distinct().filterNot(::isGranted)
        if (missing.isNotEmpty()) askOnStart.launch(missing.toTypedArray()) else askForBackgroundOnce()
    }

    override fun holdScreen(landscape: Boolean?) {
        activity.requestedOrientation = when (landscape) {
            true -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            false -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            null -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    /** На Xiaomi этот же запрос открывает окно MIUI «Контроль активности». Там нужно «Нет ограничений». */
    @SuppressLint("BatteryLife")
    override fun allowBackground() {
        try {
            turnOn.launch(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, us))
        } catch (_: ActivityNotFoundException) {
            openAppSettings()
        }
    }

    /** Сами спрашиваем один раз, дальше остаётся кнопка в плашке. */
    private fun askForBackgroundOnce() {
        val memory = activity.getPreferences(Context.MODE_PRIVATE)
        if (isUnrestricted() || !isGranted(permission.ACCESS_FINE_LOCATION) || memory.getBoolean(ASKED_BACKGROUND, false)) return
        memory.edit { putBoolean(ASKED_BACKGROUND, true) }
        allowBackground()
    }

    private fun isUnrestricted() = power.isIgnoringBatteryOptimizations(activity.packageName)

    private fun openAppSettings() = turnOn.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, us))

    private val us get() = Uri.fromParts("package", activity.packageName, null)

    private fun isGranted(name: String) =
        ContextCompat.checkSelfPermission(activity, name) == PackageManager.PERMISSION_GRANTED

    private companion object {
        const val ASKED_BACKGROUND = "asked_background"

        /** Android 12 требует спрашивать точное место только вместе с приблизительным. */
        val LOCATION = arrayOf(permission.ACCESS_COARSE_LOCATION, permission.ACCESS_FINE_LOCATION)
        val ESSENTIAL = BleRadio.requiredPermissions + permission.ACCESS_FINE_LOCATION
    }
}
