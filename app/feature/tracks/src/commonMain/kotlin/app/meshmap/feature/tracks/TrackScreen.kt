package app.meshmap.feature.tracks

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as PixelSize
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.meshmap.design.Glyph
import app.meshmap.design.Label
import app.meshmap.design.MeshmapTheme
import app.meshmap.design.Palette
import app.meshmap.design.Size
import app.meshmap.design.Space
import app.meshmap.design.WideButton
import app.meshmap.design.formatMoment
import app.meshmap.design.formatTime
import app.meshmap.design.isLandscape
import app.meshmap.design.floating
import app.meshmap.engine.TrackCard
import app.meshmap.engine.TrackPoint
import app.meshmap.engine.Vitals
import app.meshmap.map.Follow
import app.meshmap.map.LayersSheet
import app.meshmap.map.MapBackButton
import app.meshmap.map.MapCamera
import app.meshmap.map.MapCredit
import app.meshmap.map.MapIconButton
import app.meshmap.map.MapSurface
import app.meshmap.map.ZoomButtons
import app.meshmap.map.rememberGrid
import kotlinx.coroutines.delay

private val SPEEDS = listOf(30, 60, 120, 10)
private const val FRAME_MS = 50L

/** Просмотр записанного пути. */
@Composable
public fun TrackScreen(model: TracksViewModel, track: TrackCard, onBack: () -> Unit) {
    val points by produceState<List<TrackPoint>?>(null, track.id) { value = model.points(track.id) }
    val playback = remember(points) { points?.takeIf { it.isNotEmpty() }?.let(::Playback) }
    val layers by model.layerChoice.layers.collectAsStateWithLifecycle()
    val camera = remember { MapCamera(Follow.Off) }
    var time by rememberSaveable { mutableStateOf(track.startedAt) }
    var speed by rememberSaveable { mutableStateOf(SPEEDS.first()) }
    var playing by rememberSaveable { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }

    DisposableEffect(model) { onDispose(model.layerChoice::reset) }
    LaunchedEffect(playback) { playback?.let { camera.fit(it.bounds) } }
    LaunchedEffect(playback, playing, speed) {
        while (playing && playback != null) {
            delay(FRAME_MS)
            time = (time + FRAME_MS * speed).coerceAtMost(playback.end)
            if (time == playback.end) playing = false
        }
    }

    val colors = MeshmapTheme.colors
    val scene = remember(playback, time, layers, colors) { buildScene(layers, playback, time, colors::of) }
    val timeline = @Composable { modifier: Modifier ->
        if (playback != null) Timeline(playback, time, { time = it }, modifier)
    }
    val play = @Composable { modifier: Modifier ->
        val toggle = {
            if (playback != null && time >= playback.end) time = playback.start
            playing = !playing
        }
        PlayButton(playing, toggle, modifier)
    }
    val faster = @Composable { SpeedButton(speed) { speed = SPEEDS[(SPEEDS.indexOf(speed) + 1) % SPEEDS.size] } }

    Box(Modifier.fillMaxSize().background(colors.window)) {
        Column {
            Box(Modifier.weight(1f)) {
                val grid = rememberGrid(camera, layers.background, model.coverage)
                MapSurface(scene.copy(grid = grid), camera, self = null, onTap = {}, onLongPress = { _, _ -> }, Modifier.fillMaxSize())
                MapButtons(track, camera, choosing, onLayers = { choosing = !choosing }, onBack)
                MapCredit(layers.background, Modifier.align(Alignment.BottomStart).padding(start = Space.l, bottom = Space.xs))
            }
            if (isLandscape()) {
                Row(
                    Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                        .padding(Space.m),
                    Arrangement.spacedBy(Space.l),
                    Alignment.CenterVertically,
                ) {
                    play(Modifier.width(136.dp))
                    timeline(Modifier.weight(1f))
                    faster()
                }
            } else {
                Column(
                    Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)).padding(Space.l),
                    Arrangement.spacedBy(Space.m),
                ) {
                    Title(track)
                    timeline(Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                        play(Modifier.weight(1f))
                        faster()
                    }
                }
            }
        }
        if (choosing) {
            val choice = model.layerChoice
            LayersSheet(layers.background, layers.maps, choice::setBackground, choice::show, onDismiss = { choosing = false })
        }
    }
}

/** Кнопки поверх карты. В горизонтальном виде рядом с «Назад» ещё и название: внизу ему нет места. */
@Composable
private fun MapButtons(track: TrackCard, camera: MapCamera, choosing: Boolean, onLayers: () -> Unit, onBack: () -> Unit) {
    val insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)
    Box(Modifier.fillMaxSize().windowInsetsPadding(insets).padding(Space.m)) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            MapBackButton(onBack)
            if (isLandscape()) {
                Box(Modifier.floating().height(Size.touch).padding(horizontal = Space.l), Alignment.CenterStart) { Title(track) }
            }
        }
        MapIconButton(Glyph.Layers, "Слои", onLayers, Modifier.align(Alignment.TopEnd), active = choosing)
        ZoomButtons(camera)
    }
}

@Composable
private fun Title(track: TrackCard) {
    Column {
        Label(formatMoment(track.startedAt), style = MeshmapTheme.type.title)
        Label(track.summary, style = MeshmapTheme.type.caption, color = MeshmapTheme.colors.textSecondary)
    }
}

@Composable
private fun PlayButton(playing: Boolean, onClick: () -> Unit, modifier: Modifier) {
    WideButton(if (playing) "Пауза" else "Пуск", onClick, modifier, if (playing) Glyph.Pause else Glyph.Play, primary = true)
}

@Composable
private fun SpeedButton(speed: Int, onClick: () -> Unit) {
    WideButton("×$speed", onClick, Modifier.width(96.dp))
}

/** Время записи. В горизонтальном виде часы стоят над шкалой, в вертикальном под ней. */
@Composable
private fun Timeline(playback: Playback, time: Long, onTime: (Long) -> Unit, modifier: Modifier) {
    Column(modifier) {
        val landscape = isLandscape()
        if (landscape) Times(time, playback.end)
        TimeBar(playback, time, onTime)
        if (!landscape) Times(time, playback.end)
    }
}

@Composable
private fun Times(now: Long, end: Long) {
    val digits = MeshmapTheme.type.title.copy(fontFamily = FontFamily.Monospace)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Label(formatTime(now), Modifier.weight(1f), digits)
        Label(formatTime(end), style = digits.copy(fontSize = MeshmapTheme.type.caption.fontSize), color = MeshmapTheme.colors.textSecondary)
    }
}

/** Цвет показывает, когда я был жив, ранен или мёртв. */
@Composable
private fun TimeBar(playback: Playback, time: Long, onTime: (Long) -> Unit) {
    val colors = MeshmapTheme.colors
    val length = (playback.end - playback.start).coerceAtLeast(1)
    val current by rememberUpdatedState(onTime)
    Canvas(
        Modifier.fillMaxWidth().height(48.dp)
            .pointerInput(playback) {
                fun pick(x: Float) = current(playback.start + ((x / size.width).coerceIn(0f, 1f) * length).toLong())
                awaitEachGesture {
                    val down = awaitFirstDown()
                    pick(down.position.x)
                    drag(down.id) { change ->
                        change.consume()
                        pick(change.position.x)
                    }
                }
            },
    ) {
        val thumb = 32.dp.toPx()
        val bar = 12.dp.toPx()
        val gap = 1.dp.toPx()
        val travel = size.width - thumb
        fun x(at: Long) = thumb / 2 + travel * (at - playback.start) / length
        val top = (size.height - bar) / 2
        playback.stretches.forEachIndexed { index, stretch ->
            // Крайние куски доходят до самых краёв.
            val from = if (index == 0) 0f else x(stretch.from) + gap
            val to = if (index == playback.stretches.lastIndex) size.width else x(stretch.to) - gap
            if (to > from) drawRoundRect(colors.of(stretch.vitals), Offset(from, top), PixelSize(to - from, bar), CornerRadius(2.dp.toPx()))
        }
        val left = x(time.coerceIn(playback.start, playback.end)) - thumb / 2
        val margin = 3.dp.toPx()
        drawRect(colors.window, Offset(left - margin, top), PixelSize(thumb + margin * 2, bar))
        drawRoundRect(colors.active, Offset(left, (size.height - thumb) / 2), PixelSize(thumb, thumb), CornerRadius(6.dp.toPx()))
    }
}

private fun Palette.of(vitals: Vitals): Color = when (vitals) {
    Vitals.Alive -> self
    Vitals.Wounded -> help
    Vitals.Dead -> dead
}
