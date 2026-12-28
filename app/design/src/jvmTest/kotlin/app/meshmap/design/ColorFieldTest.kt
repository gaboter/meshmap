package app.meshmap.design

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.meshmap.engine.Paint
import app.meshmap.preferences.UserSettings
import kotlin.test.Test
import kotlin.test.assertEquals

class ColorFieldTest {

    @Test
    fun `Готовый цвет после разбора остаётся тем же`() {
        val colors = UnitColor.entries.map { it.night } + listOf(Color.Black, Color.White, Color.Gray, Color(0xFF7A9426))
        colors.forEach { assertEquals(Paint.Own((it.value shr 32).toInt() and 0xFFFFFF), Hsv.of(it).paint) }
    }

    /** Поле 400×400, под ним полоса. Одна точка макета равна одному пикселю. */
    @Test
    fun `Цвет идёт за пальцем и за краем не меняется`() {
        var color by mutableStateOf(Hsv(0f, 0f, 0f))
        val scene = ImageComposeScene(400, 464, Density(1f)) {
            MeshmapTheme(UserSettings()) {
                Column {
                    ColorField(color, { color = it }, Modifier.fillMaxWidth().height(400.dp))
                    HueBar(color, { color = it })
                }
            }
        }
        fun drag(from: Offset, to: Offset) = listOf(PointerEventType.Press to from, PointerEventType.Move to to, PointerEventType.Release to to)
            .forEachIndexed { index, (type, at) -> scene.sendPointerEvent(type, at); scene.render(index * 16_000_000L) }
        try {
            scene.render()
            drag(Offset(10f, 10f), Offset(300f, 100f))
            assertEquals(Hsv(0f, 0.75f, 0.75f), color)
            drag(Offset(20f, 430f), Offset(200f, 430f))
            assertEquals(Hsv(180f, 0.75f, 0.75f), color)
            drag(Offset(20f, 430f), Offset(900f, 430f))
            assertEquals(Hsv(360f, 0.75f, 0.75f), color)
        } finally {
            scene.close()
        }
    }
}
