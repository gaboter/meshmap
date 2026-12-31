package app.meshmap.design

import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString

/** Страница meshmap в настройках телефона. Разрешение, в котором отказали, вернуть можно только там. */
public fun openAppSettings(): Unit = openLink(UIApplicationOpenSettingsURLString)

/** Открывает адрес в Safari или в том приложении, которому он принадлежит. */
public fun openLink(address: String) {
    val url = NSURL.URLWithString(address) ?: return
    UIApplication.sharedApplication.openURL(url, options = emptyMap<Any?, Any?>(), completionHandler = null)
}
