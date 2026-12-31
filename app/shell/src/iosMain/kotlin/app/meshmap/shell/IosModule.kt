package app.meshmap.shell

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.meshmap.atlas.Coverage
import app.meshmap.atlas.FileMaps
import app.meshmap.atlas.IncomingMaps
import app.meshmap.atlas.MapCourier
import app.meshmap.atlas.MyMaps
import app.meshmap.atlas.OfflineMaps
import app.meshmap.atlas.OpenStreetMapSearch
import app.meshmap.atlas.PlaceSearch
import app.meshmap.atlas.TileLibrary
import app.meshmap.atlas.readMbTiles
import app.meshmap.bluetooth.AppleRadio
import app.meshmap.bluetooth.Radio
import app.meshmap.engine.CoreCalls
import app.meshmap.engine.RustEngine
import app.meshmap.engine.SwiftCore
import app.meshmap.feature.entry.EntryViewModel
import app.meshmap.feature.game.GameViewModel
import app.meshmap.feature.maps.MapsViewModel
import app.meshmap.feature.markers.MarkersViewModel
import app.meshmap.feature.server.ServerViewModel
import app.meshmap.feature.settings.SettingsViewModel
import app.meshmap.feature.settings.UpdateViewModel
import app.meshmap.feature.tracks.TracksViewModel
import app.meshmap.journal.DeviceInfo
import app.meshmap.journal.FileJournal
import app.meshmap.journal.Journal
import app.meshmap.journal.openJournal
import app.meshmap.location.AppleNavigator
import app.meshmap.location.Navigator
import app.meshmap.map.MapCamera
import app.meshmap.markers.FileMarkerKits
import app.meshmap.markers.MarkerKits
import app.meshmap.net.AppleNet
import app.meshmap.net.Http
import app.meshmap.preferences.UserPreferences
import app.meshmap.server.JournalCourier
import app.meshmap.server.PhoneInfo
import app.meshmap.server.ServerLink
import app.meshmap.server.WebSocketServerLink
import app.meshmap.session.DeviceSession
import app.meshmap.session.GameSession
import app.meshmap.session.IosPresence
import app.meshmap.session.Presence
import app.meshmap.update.PageUpdates
import app.meshmap.update.Updates
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.IOException
import okio.Path
import okio.Path.Companion.toPath
import okio.SYSTEM
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUserDomainMask
import platform.posix.CLOCK_MONOTONIC_RAW
import platform.posix.clock_gettime_nsec_np

/** Единственное место, где интерфейсы встречаются с теми, кто их выполняет на iPhone. */
internal fun iosModule(core: CoreCalls) = module {
    single { CoroutineScope(SupervisorJob() + Dispatchers.Default) }
    single<Http> { AppleNet() }

    single { DeviceInfo.current() }
    single { openJournal(files / "journal") }
    single<Journal> { get<FileJournal>() }
    single {
        val journal = get<FileJournal>()
        JournalExporter {
            withContext(Dispatchers.IO) {
                try {
                    journal.export(NSTemporaryDirectory().toPath() / "meshmap-журнал.txt").toString()
                } catch (_: IOException) {
                    null
                }
            }
        }
    }

    single<Radio> { AppleRadio(get()) }
    single<Navigator> { AppleNavigator(files, get()) }
    single<Presence>(createdAtStart = true) { IosPresence(get()) }
    single {
        val phone = get<DeviceInfo>()
        WebSocketServerLink(get(), PhoneInfo(phone.device, phone.system, phone.app), get(), get())
    }
    single<ServerLink> { get<WebSocketServerLink>() }
    single(createdAtStart = true) { JournalCourier(get(), get(), get()) }
    single<IncomingMaps>(createdAtStart = true) {
        val session = get<GameSession>()
        MapCourier(files / "from-server", get<WebSocketServerLink>(), get(), session.snapshot.map { it?.game }, session::request, get(), get())
    }
    single(createdAtStart = true) { MapNotification(get(), get()) }
    single(createdAtStart = true) { DownloadNotification(get(), get()) }
    single<GameSession>(createdAtStart = true) {
        val openEngine = { RustEngine((files / "meshmap.db").toString(), SwiftCore(core), ::steadyMs) }
        DeviceSession(openEngine, get(), get(), get(), get(), get(), get())
    }

    single { UserPreferences(PreferenceDataStoreFactory.createWithPath { files / "settings.preferences_pb" }) }
    single { FileMaps(files / "maps", ::readMbTiles, get()) }
    single<MyMaps> { get<FileMaps>() }
    single<MarkerKits> { FileMarkerKits(files / "markers", get()) }
    single<Updates> { PageUpdates(get(), get<DeviceInfo>().app, get()) }
    single<PlaceSearch> { OpenStreetMapSearch(get(), get<DeviceInfo>().app) }
    single { TileLibrary(get(), get(), get<DeviceInfo>().app) }
    single<OfflineMaps> { get<TileLibrary>().regions }
    single<Coverage> { get<TileLibrary>().coverage }
    // Одна на всё приложение: после настроек карта остаётся на том же месте.
    single { MapCamera() }

    viewModelOf(::EntryViewModel)
    viewModelOf(::GameViewModel)
    viewModelOf(::SettingsViewModel)
    viewModelOf(::UpdateViewModel)
    viewModelOf(::MapsViewModel)
    viewModelOf(::TracksViewModel)
    viewModelOf(::MarkersViewModel)
    viewModelOf(::ServerViewModel)
}

/** Здесь лежит всё, что приложение хранит. Игрок этой папки не видит. */
private val files: Path by lazy {
    val support = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, expandTilde = true).first() as String
    // На новом телефоне этой папки ещё нет.
    support.toPath().also { FileSystem.SYSTEM.createDirectories(it) }
}

/** Эти часы идут и пока телефон спит. */
@OptIn(ExperimentalForeignApi::class)
private fun steadyMs(): Long = (clock_gettime_nsec_np(CLOCK_MONOTONIC_RAW.toUInt()) / 1_000_000u).toLong()
