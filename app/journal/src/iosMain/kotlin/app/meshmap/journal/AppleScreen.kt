package app.meshmap.journal

import platform.Foundation.NSNotificationCenter
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationProtectedDataDidBecomeAvailable
import platform.UIKit.UIApplicationProtectedDataWillBecomeUnavailable
import platform.UIKit.UIApplicationWillEnterForegroundNotification

/**
 * Когда приложение видно и когда телефон заблокирован: по этому потом судим о связи с погашенным экраном.
 *
 * О самом экране iPhone не говорит. О блокировке сообщает секунд через десять после неё и только на телефоне с паролем.
 */
public fun Journal.recordScreen() {
    fun on(notification: String?, event: String, text: String) {
        NSNotificationCenter.defaultCenter.addObserverForName(notification, null, null) { info(Part.Screen, event, text) }
    }
    on(UIApplicationDidEnterBackgroundNotification, "hidden", "Приложение не на экране")
    on(UIApplicationWillEnterForegroundNotification, "shown", "Приложение на экране")
    on(UIApplicationProtectedDataWillBecomeUnavailable, "locked", "Телефон заблокирован")
    on(UIApplicationProtectedDataDidBecomeAvailable, "unlocked", "Телефон разблокирован")
}
