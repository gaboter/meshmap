package app.meshmap.shell

import app.meshmap.session.NotificationPage

/** Зачем открыли приложение, если не значком. */
public sealed interface OpenRequest {
    /** Ссылка вида `meshmap://open#<код>`. */
    public data class Link(val text: String) : OpenRequest

    /** Кнопка уведомления. */
    public data class Page(val page: NotificationPage) : OpenRequest
}
