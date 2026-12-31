package app.meshmap.map

import androidx.compose.ui.graphics.toArgb
import app.meshmap.engine.Vitals

/** Имена картинок [MapImages] на карте: у одинаковых картинок одно имя. */
internal val MapUnit.key: String
    get() = "unit/$isMe/$paint/${vitals.paint.takeIf { isMe && !vitals.isAlive }}/$old/${heading != null}"
internal val Vitals.key: String get() = "vitals/$sign/$paint"
internal val MapLabel.key: String get() = "label/${color.toArgb()}/$text"
internal val MapGroup.key: String get() = "group/${members.size}/${worst.key}"
internal val MarkerIcon.key: String
    get() = when (this) {
        is MarkerIcon.Common -> sign.name
        is MarkerIcon.Own -> if (picture == null) "own/none" else "own/$name"
    }

/** Цвет 0xAARRGGBB так, как его понимает MapLibre. */
internal fun Int.toRgba(): String =
    "rgba(${this shr 16 and 0xFF},${this shr 8 and 0xFF},${this and 0xFF},${(this ushr 24) / 255.0})"
