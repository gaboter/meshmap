package app.meshmap.android

import android.content.Intent
import app.meshmap.session.notificationPage
import app.meshmap.shell.OpenRequest

internal fun Intent.openRequest(): OpenRequest? {
    // Из списка недавних приходит старый запрос, на который уже ответили.
    if (flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
    val link = dataString?.takeIf { action == Intent.ACTION_VIEW }
    return if (link != null) OpenRequest.Link(link) else notificationPage()?.let(OpenRequest::Page)
}
