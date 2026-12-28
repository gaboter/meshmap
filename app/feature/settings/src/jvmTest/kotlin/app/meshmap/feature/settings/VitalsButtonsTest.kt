package app.meshmap.feature.settings

import app.meshmap.design.UnitColor
import app.meshmap.design.VitalsSign
import app.meshmap.engine.Event
import app.meshmap.engine.Vitals
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VitalsButtonsTest {
    private val own = Vitals(7, "Отдых", VitalsSign.Tent.ordinal, UnitColor.Brown.paint)

    @Test
    fun `Своя кнопка удаляется с вопросом, стандартная без него`() {
        assertTrue(own.asksToRemove(Vitals.ALIVE))
        assertFalse(Vitals.Wounded.asksToRemove(Vitals.ALIVE))
        assertFalse(Vitals.Dead.asksToRemove(null))
    }

    @Test
    fun `Нынешнее состояние удаляется с вопросом, кроме «Жив»`() {
        assertTrue(Vitals.Wounded.asksToRemove(Vitals.WOUNDED))
        assertTrue(Vitals.Dead.asksToRemove(Vitals.DEAD))
        assertFalse(Vitals.Alive.asksToRemove(Vitals.ALIVE))
    }

    @Test
    fun `Без названия кнопку не сохранить`() {
        assertFalse(ButtonDraft().isReady)
        assertFalse(ButtonDraft(title = "  ").isReady)
        assertTrue(ButtonDraft(title = "Отдых").isReady)
    }

    @Test
    fun `Правка меняет ту же кнопку, новая идёт без номера`() {
        assertEquals(Event.PutButton(7, "Отдых", own.sign, own.paint), ButtonDraft(own).toCommand())
        assertEquals(Event.PutButton(null, "Сон", VitalsSign.Tent.ordinal, UnitColor.Brown.paint), ButtonDraft(title = " Сон ").toCommand())
    }
}
