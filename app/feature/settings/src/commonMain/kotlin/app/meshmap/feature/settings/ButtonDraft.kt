package app.meshmap.feature.settings

import app.meshmap.design.UnitColor
import app.meshmap.design.VitalsSign
import app.meshmap.engine.Event
import app.meshmap.engine.Paint
import app.meshmap.engine.Vitals

/** Кнопка состояния, пока её правят. [id] `null`: новая. */
public data class ButtonDraft(
    val id: Int? = null,
    val title: String = "",
    val sign: VitalsSign = VitalsSign.Tent,
    val paint: Paint = UnitColor.Brown.paint,
) {
    public constructor(button: Vitals) : this(button.id, button.title, VitalsSign.of(button), button.paint)

    val isReady: Boolean get() = title.isNotBlank()

    /** Как кнопка выглядела бы в цвете [paint]. */
    public fun look(paint: Paint): Vitals = Vitals(id ?: 0, title, sign.ordinal, paint)

    /** Слишком длинное название обрежет ядро. */
    internal fun toCommand() = Event.PutButton(id, title.trim(), sign.ordinal, paint)
}
