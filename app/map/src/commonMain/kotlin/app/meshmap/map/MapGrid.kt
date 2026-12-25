package app.meshmap.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.snapshotFlow
import app.meshmap.geo.Coverage
import app.meshmap.geo.Grid
import app.meshmap.geo.TileSource
import app.meshmap.geo.buildGrid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.withContext

/** Пересчитываем не на каждом кадре движения, поэтому берём с запасом за краями экрана. */
private const val STEP_MS = 200L
private const val RESERVE = 1.5

/** Сетка для мест, где у телефона нет карты. Следит за движением карты и за тем, что загрузилось. */
@OptIn(FlowPreview::class)
@Composable
public fun rememberGrid(camera: MapCamera, source: TileSource?, coverage: Coverage): Grid? =
    produceState<Grid?>(null, camera, source, coverage) {
        combine(snapshotFlow { camera.view }.filterNotNull(), coverage.changes) { view, _ -> view }
            .sample(STEP_MS)
            .collect { view ->
                val wide = view.copy(width = (view.width * RESERVE).toInt(), height = (view.height * RESERVE).toInt())
                value = withContext(Dispatchers.Default) { buildGrid(wide, source, coverage) }
            }
    }.value
