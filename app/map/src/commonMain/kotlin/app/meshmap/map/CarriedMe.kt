package app.meshmap.map

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

/**
 * Я посередине экрана, пока карта едет за мной.
 *
 * Если рисовать меня на самой карте, с каждой новой точкой GPS капля прыгает вперёд, а карта её догоняет.
 * Здесь капля стоит на месте, и её поворот не заставляет карту перерисовываться.
 */
@Composable
internal fun CarriedMe(unit: MapUnit, images: MapImages, arrow: MyArrow, camera: MapCamera, modifier: Modifier = Modifier) {
    val image = remember(images, unit.vitals, unit.paint, unit.old, unit.heading != null) { images.unit(unit) }
    Image(
        bitmap = image,
        contentDescription = null,
        modifier = modifier.graphicsLayer {
            // За взглядом поворачивается сама карта, и нос всегда смотрит вверх.
            rotationZ = if (camera.follow == Follow.Heading) 0f else ((arrow.degrees ?: 0.0) - (camera.view?.bearing ?: 0.0)).toFloat()
        },
    )
}
