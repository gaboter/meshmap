package app.meshmap.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import org.jetbrains.compose.resources.vectorResource

/** Знак в цветах текущей темы. Картинки нарисованы в ночных. */
@Composable
public fun rememberSignPainter(sign: Sign): Painter {
    val colors = MeshmapTheme.colors
    val vector = vectorResource(sign.resource)
    return rememberVectorPainter(remember(vector, colors) { vector.recolored { colors.paint(sign, it) } })
}

/** Во что превращается ночной цвет знака. */
internal fun Palette.paint(sign: Sign, night: Color): Color {
    val marker = sign >= Sign.Infantry
    val color = when (night.copy(alpha = 1f)) {
        NightPalette.outline -> outline
        NightPalette.enemy -> enemy
        NightPalette.own -> if (marker) own else good
        NightPalette.help -> if (marker) help else medium
        NightPalette.textSecondary -> textSecondary
        NightPalette.text -> text
        NightPalette.dead -> dead
        else -> error("Нет роли для цвета $night в знаке $sign")
    }
    return color.copy(alpha = night.alpha)
}

private fun ImageVector.recolored(paint: (Color) -> Color): ImageVector =
    ImageVector.Builder(name, defaultWidth, defaultHeight, viewportWidth, viewportHeight, tintColor, tintBlendMode, autoMirror)
        .also { it.addAll(root, paint) }.build()

private fun ImageVector.Builder.addAll(group: VectorGroup, paint: (Color) -> Color) {
    fun Brush?.painted() = if (this is SolidColor) SolidColor(paint(value)) else this
    group.forEach { node ->
        when (node) {
            is VectorPath -> addPath(
                node.pathData, node.pathFillType, node.name, node.fill.painted(), node.fillAlpha, node.stroke.painted(), node.strokeAlpha,
                node.strokeLineWidth, node.strokeLineCap, node.strokeLineJoin, node.strokeLineMiter,
            )
            is VectorGroup -> {
                addGroup(
                    node.name, node.rotation, node.pivotX, node.pivotY, node.scaleX, node.scaleY,
                    node.translationX, node.translationY, node.clipPathData,
                )
                addAll(node, paint)
                clearGroup()
            }
        }
    }
}
