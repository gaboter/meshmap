package app.meshmap.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.meshmap.design.openAppSettings
import app.meshmap.feature.game.DeviceControls
import app.meshmap.session.Notifications
import platform.CoreBluetooth.CBCentralManager
import platform.CoreBluetooth.CBCentralManagerOptionShowPowerAlertKey
import platform.CoreBluetooth.CBManager
import platform.CoreBluetooth.CBManagerAuthorizationDenied
import platform.CoreBluetooth.CBManagerAuthorizationRestricted
import platform.CoreLocation.CLAccuracyAuthorization
import platform.CoreLocation.CLLocationManager
import platform.CoreLocation.CLLocationManagerDelegateProtocol
import platform.CoreLocation.kCLAuthorizationStatusNotDetermined
import platform.Foundation.NSNotificationCenter
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.darwin.NSObject

/**
 * Показывает системные вопросы: разрешения, включение Bluetooth и GPS. Создавать в главном потоке.
 *
 * [onChanged] вызывается каждый раз, когда игрок вернулся в приложение или ответил системе:
 * пока приложение было в стороне, он мог что-то включить или разрешить.
 */
public class IosControls(private val onChanged: () -> Unit) : DeviceControls {

    /** Обёртка вокруг экрана. Она появляется позже, чем этот объект. */
    public var screen: ScreenController? = null

    /** С приблизительным местом iPhone обновляет его несколько раз в час, и показывать отряду нечего. */
    override var worksInBackground: Boolean by mutableStateOf(true)
        private set

    private val listener = LocationListener { onLocationAnswer() }
    private val location = CLLocationManager().apply { delegate = listener }
    private var answered = location.authorizationStatus

    /** Что спросить, когда игрок ответит про место: два вопроса сразу закрыли бы друг друга. */
    private var next: (() -> Unit)? = null

    /** Пока он жив, система показывает свой вопрос о Bluetooth. */
    private var bluetooth: CBCentralManager? = null

    init {
        worksInBackground = isPrecise()
        NSNotificationCenter.defaultCenter.addObserverForName(UIApplicationDidBecomeActiveNotification, null, null) { onChanged() }
    }

    override fun enableBluetooth() {
        when (CBManager.authorization) {
            CBManagerAuthorizationDenied, CBManagerAuthorizationRestricted -> openAppSettings()
            // Включить Bluetooth сами не можем. Новый объект просит систему спросить об этом игрока, а если надо, то и о разрешении.
            else -> bluetooth = CBCentralManager(delegate = null, queue = null, options = mapOf<Any?, Any?>(CBCentralManagerOptionShowPowerAlertKey to true))
        }
    }

    override fun enableGps() {
        if (isAsked()) openAppSettings() else location.requestWhenInUseAuthorization()
    }

    override fun allowBackground(): Unit = openAppSettings()

    override fun holdScreen(landscape: Boolean?) {
        screen?.hold(landscape)
    }

    /** О Bluetooth система спросит сама, когда включится радио. */
    override fun prepare(withBluetooth: Boolean) {
        val askRest = { if (withBluetooth) Notifications.ask() }
        if (isAsked()) {
            askRest()
        } else {
            next = askRest
            location.requestWhenInUseAuthorization()
        }
    }

    /** Система вызывает это и сама по себе, сразу после создания [location]. */
    private fun onLocationAnswer() {
        worksInBackground = isPrecise()
        if (!isAsked()) return
        next?.invoke()
        next = null
        if (answered != location.authorizationStatus) {
            answered = location.authorizationStatus
            onChanged()
        }
    }

    private fun isAsked() = location.authorizationStatus != kCLAuthorizationStatusNotDetermined

    private fun isPrecise() = !isAsked() || location.accuracyAuthorization == CLAccuracyAuthorization.CLAccuracyAuthorizationFullAccuracy
}

private class LocationListener(private val onAnswer: () -> Unit) : NSObject(), CLLocationManagerDelegateProtocol {
    override fun locationManagerDidChangeAuthorization(manager: CLLocationManager) = onAnswer()
}
