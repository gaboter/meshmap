package app.meshmap.server

import app.meshmap.engine.MapPlace
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Текстовое сообщение WebSocket. Заполнено ровно одно поле. */
@Serializable
internal data class Note(val ping: Long? = null, val pong: Long? = null, val sealed: String? = null)

/** То, что лежит внутри [Note.sealed]. */
@Serializable
internal sealed interface Letter {
    @Serializable @SerialName("hello")
    data class Hello(val player: Long, val device: String, val system: String, val app: String) : Letter

    @Serializable @SerialName("status")
    data class Status(val phones: List<Long>) : Letter

    /** Карты, включённые на сервере. Приходит заново, когда список или положение изменились. */
    @Serializable @SerialName("maps")
    data class Maps(val maps: List<Item>) : Letter

    @Serializable
    data class Item(val id: String, val name: String, val bytes: Long, val place: MapPlace? = null, val opacity: Float = 1f)
}
