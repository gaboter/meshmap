package app.meshmap.android

import android.Manifest.permission
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import app.meshmap.bluetooth.BleRadio
import app.meshmap.feature.game.DeviceControls
import kotlinx.coroutines.launch

/** Показывает системные вопросы: разрешения, включение Bluetooth и GPS. */
class SystemControls(private val activity: ComponentActivity, private val onChanged: () -> Unit) : DeviceControls {

    private val turnOn = activity.registerForActivityResult(StartActivityForResult()) { onChanged() }

    /** Запрос после нажатия на кнопку. Если Android молча отказал, ведём в настройки приложения. */
    private val askOnTap = activity.registerForActivityResult(RequestMultiplePermissions()) { answers ->
        onChanged()
        val refusedForGood = answers.any { (name, allowed) ->
            !allowed && name in ESSENTIAL && !activity.shouldShowRequestPermissionRationale(name)
        }
        if (refusedForGood) openAppSettings()
    }

    private val askOnStart = activity.registerForActivityResult(RequestMultiplePermissions()) { onChanged() }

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
        if (missing.isNotEmpty()) askOnStart.launch(missing.toTypedArray())
    }

    private fun openAppSettings() {
        val page = Uri.fromParts("package", activity.packageName, null)
        turnOn.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, page))
    }

    private fun isGranted(name: String) =
        ContextCompat.checkSelfPermission(activity, name) == PackageManager.PERMISSION_GRANTED

    private companion object {
        /** Android 12 требует спрашивать точное место только вместе с приблизительным. */
        val LOCATION = arrayOf(permission.ACCESS_COARSE_LOCATION, permission.ACCESS_FINE_LOCATION)
        val ESSENTIAL = BleRadio.requiredPermissions + permission.ACCESS_FINE_LOCATION
    }
}
