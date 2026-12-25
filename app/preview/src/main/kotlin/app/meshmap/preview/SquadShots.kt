package app.meshmap.preview

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import app.meshmap.engine.Game
import app.meshmap.engine.GameCard
import app.meshmap.engine.Player
import app.meshmap.engine.Recording
import app.meshmap.engine.Vitals
import app.meshmap.feature.entry.CallsignScreen
import app.meshmap.feature.entry.CodeProblem
import app.meshmap.feature.entry.CreateSquadScreen
import app.meshmap.feature.entry.EntryScreen
import app.meshmap.feature.entry.FirstLaunchScreen
import app.meshmap.feature.entry.ScanScreen
import app.meshmap.feature.entry.SquadsScreen
import app.meshmap.feature.markers.AddMarkerScreen
import app.meshmap.feature.markers.DeleteMarkersScreen
import app.meshmap.feature.markers.MarkersScreen
import app.meshmap.feature.markers.NewMarkerScreen
import app.meshmap.feature.markers.OpenedKitScreen
import app.meshmap.feature.markers.ShareMarkersScreen
import app.meshmap.feature.settings.HelpDialog
import app.meshmap.feature.settings.InterfaceScreen
import app.meshmap.feature.settings.PlayersScreen
import app.meshmap.feature.settings.Section
import app.meshmap.feature.settings.SectionNotes
import app.meshmap.feature.settings.SettingsFrame
import app.meshmap.feature.settings.SettingsScreen
import app.meshmap.feature.settings.SquadCodeScreen
import app.meshmap.feature.settings.SquadScreen
import app.meshmap.feature.settings.UpdateState
import app.meshmap.files.loadPicture
import app.meshmap.markers.MarkerKit
import app.meshmap.markers.SharedMarker
import app.meshmap.preferences.UserSettings
import app.meshmap.update.Release

private val nothing = {}
private val notes = SectionNotes("Полигон.kmz", Recording(on = true), "Отряд Северный", server = null)
private val newVersion = Release("0.3.0", "https://github.com", 41_000_000, sha256 = null)
private val longNotes = SectionNotes("Полигон у Приозерска, осень.kmz", Recording(on = true, failed = true), "Отряд Северный, вторая группа", "Большой компьютер штаба")
private val computer = Player(50, "Штаб", server = true, vitals = Vitals.Alive, lastHeard = now)
private val led = game.copy(players = game.players + computer)
private val followed = crowd.copy(players = crowd.players + computer)
private val alone = game.copy(players = game.players.take(1))
private val pictures = FakeKits.kit.value.own.associate { it.id to checkNotNull(loadPicture(samplePicture, 128)) }

/** Вход, список настроек, отряд, интерфейс и метки. */
internal fun squadShots(landscape: Boolean) = entryShots(landscape) + settingsShots(landscape) + markerShots(landscape)

private fun entryShots(landscape: Boolean): List<Shot> {
    val first = if (landscape) Offset(600f, 60f) else Offset(200f, 130f)
    val past = games + (13L..22L).map { GameCard(it, "Полигон $it", now - it * 26 * 3_600_000, now, canResume = false) }
    return listOf(
        Shot("first") { FirstLaunchScreen {} },
        Shot("entry") { EntryScreen("Ворон", nothing, nothing, nothing, nothing, nothing) },
        Shot("entry-long", scale = 130) { EntryScreen("Очень длинный позывной", nothing, nothing, nothing, nothing, nothing) },
        Shot("callsign") { CallsignScreen("Ворон", {}, nothing) },
        Shot("create") { CreateSquadScreen({}, nothing) },
        Shot("squads") { SquadsScreen(past, {}, {}, nothing) },
        Shot("squads-delete", swipe = first, tap = first.copy(x = if (landscape) 820f else 340f)) { SquadsScreen(past, {}, {}, nothing) },
        Shot("squads-empty") { SquadsScreen(emptyList(), {}, {}, nothing) },
        Shot("scan") { ScanScreen(null, {}, nothing) },
        Shot("scan-ended") { ScanScreen(CodeProblem.GameEnded, {}, nothing) },
        Shot("scan-computer") { ScanScreen(CodeProblem.LonelyComputer, {}, nothing) },
    )
}

private fun settingsShots(landscape: Boolean): List<Shot> {
    val color = if (landscape) Offset(650f, 70f) else Offset(200f, 410f)
    val leave = if (landscape) Offset(200f, 345f) else Offset(200f, 462f)
    val player = if (landscape) Offset(420f, 130f) else Offset(160f, 270f)
    return listOf(
        Shot("settings") { SettingsScreen(notes, nothing, {}, nothing, nothing, nothing) },
        help("help-checking", UpdateState.Checking),
        help("help-latest", UpdateState.Latest),
        help("help-no-answer", UpdateState.NoAnswer),
        help("help-found", UpdateState.Found(newVersion)),
        help("help-found-large", UpdateState.Found(newVersion), scale = 130),
        help("help-loading", UpdateState.Downloading(newVersion, 0.4f)),
        help("help-loading-large", UpdateState.Downloading(newVersion, 0.4f), scale = 130),
        help("help-failed", UpdateState.Failed(newVersion, broken = false)),
        help("help-broken", UpdateState.Failed(newVersion, broken = true)),
        help("help-not-allowed", UpdateState.NotAllowed),
        Shot("settings-ask", tap = if (landscape) null else Offset(200f, 800f)) { SettingsScreen(notes, nothing, {}, nothing, nothing, nothing) },
        Shot("settings-end", scale = if (landscape) 100 else 130, scroll = Offset(140f, 250f)) {
            SettingsFrame(Section.Maps, notes, nothing, {}, nothing, nothing, nothing) { SettingsScreen(notes, nothing, {}, nothing, nothing, nothing) }
        },
        Shot("settings-large", scale = 130) { SettingsFrame(Section.Squad, longNotes, {}, {}, nothing, nothing, nothing) { SettingsScreen(longNotes, nothing, {}, nothing, nothing, nothing) } },
        Shot("settings-solo") { SettingsScreen(notes.copy(squad = null), nothing, {}, nothing, nothing, nothing) },
        framed("interface", Section.Interface, tap = Offset(320f, 14f)) { InterfaceScreen(UserSettings(scale = 120), {}, nothing, nothing) },
        Shot("squad") { Squad(led) },
        Shot("squad-long", scale = 130) { Squad(followed) },
        Shot("squad-color", tap = color) { Squad(led) },
        Shot("squad-leave", tap = leave) { Squad(led) },
        Shot("code") { SquadCodeScreen(led, {}, nothing, nothing) },
        Shot("code-member") { SquadCodeScreen(followed, {}, nothing, nothing) },
        Shot("players") { PlayersScreen(led, {}, nothing) },
        Shot("players-many") { PlayersScreen(followed, {}, nothing) },
        Shot("players-large", scale = 130) { PlayersScreen(led, {}, nothing) },
        Shot("players-empty") { PlayersScreen(alone, {}, nothing) },
        Shot("remove", tap = player) { PlayersScreen(led, {}, nothing) },
    )
}

/** Справка поверх настроек. */
private fun help(name: String, state: UpdateState, scale: Int = 100) = Shot(name, scale = scale) {
    SettingsFrame(Section.Interface, notes, nothing, {}, nothing, nothing, nothing) {
        SettingsScreen(notes, nothing, {}, nothing, nothing, nothing)
    }
    HelpDialog("0.2.0", state, nothing, {}, nothing, nothing, nothing)
}

private fun markerShots(landscape: Boolean): List<Shot> {
    val top = if (landscape) Offset(492f, 90f) else Offset(196f, 170f)
    val zone = if (landscape) Offset(775f, 200f) else Offset(200f, 600f)
    val spare = if (landscape) Offset(725f, 330f) else Offset(70f, 650f)
    val kit = FakeKits.kit.value
    val roomy = kit.toSpare(kit.wheel[2])
    val confirm = if (landscape) Offset(150f, 345f) else Offset(200f, 800f)
    val first = if (landscape) Offset(420f, 60f) else Offset(70f, 260f)
    val broken = FakeKits.opened.value + SharedMarker("Битая", ByteArray(8))
    return listOf(
        Shot("markers") { Markers(kit) },
        Shot("markers-large", scale = 130) { Markers(kit) },
        Shot("markers-common") { Markers(MarkerKit.Default) },
        Shot("markers-lift", drag = top to top + Offset(30f, 40f)) { Markers(kit) },
        Shot("markers-remove", drag = top to zone) { Markers(kit) },
        Shot("markers-place", drag = spare to top) { Markers(roomy) },
        framed("add-marker", Section.Markers) { AddMarkerScreen(null, {}, {}, nothing, nothing) },
        Shot("new-marker") { NewMarkerScreen(pictures.values.first(), { _, _ -> }, nothing) },
        Shot("share-markers") { ShareMarkersScreen(kit.own, pictures, {}, nothing) },
        Shot("delete-markers", tap = first) { DeleteMarkersScreen(kit.own, pictures, {}, nothing) },
        Shot("delete-markers-ask", tap = first, then = confirm) { DeleteMarkersScreen(kit.own, pictures, {}, nothing) },
        Shot("opened-kit") { OpenedKitScreen(broken, {}, nothing) },
    )
}

private fun framed(name: String, section: Section, tap: Offset? = null, content: @Composable () -> Unit) =
    Shot(name, tap) { SettingsFrame(section, notes, {}, {}, nothing, nothing, nothing, content) }

@Composable
private fun Squad(game: Game) {
    var settings by remember { mutableStateOf(UserSettings()) }
    SquadScreen(game, "Ворон", settings, { settings = it }, nothing, nothing, nothing, nothing, nothing)
}

@Composable
private fun Markers(start: MarkerKit) {
    var kit by remember { mutableStateOf(start) }
    SettingsFrame(Section.Markers, notes, {}, {}, nothing, nothing, nothing) {
        MarkersScreen(kit, pictures, { kit = it }, nothing, nothing, nothing, nothing)
    }
}
