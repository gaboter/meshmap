package app.meshmap.android

import android.os.SystemClock
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import app.meshmap.atlas.FileMaps
import app.meshmap.atlas.IncomingMaps
import app.meshmap.atlas.MapCourier
import app.meshmap.atlas.MyMaps
import app.meshmap.atlas.OfflineMaps
import app.meshmap.atlas.OpenStreetMapSearch
import app.meshmap.atlas.PlaceSearch
import app.meshmap.atlas.TileLibrary
import app.meshmap.atlas.readMbTiles
import app.meshmap.bluetooth.BleRadio
import app.meshmap.bluetooth.Radio
import app.meshmap.engine.RustEngine
import app.meshmap.feature.entry.EntryViewModel
import app.meshmap.feature.game.GameViewModel
import app.meshmap.feature.maps.MapsViewModel
import app.meshmap.feature.markers.MarkersViewModel
import app.meshmap.feature.server.ServerViewModel
import app.meshmap.feature.settings.SettingsViewModel
import app.meshmap.feature.settings.UpdateViewModel
import app.meshmap.feature.tracks.TracksViewModel
import app.meshmap.geo.Coverage
import app.meshmap.journal.DeviceInfo
import app.meshmap.journal.FileJournal
import app.meshmap.journal.Journal
import app.meshmap.location.GpsNavigator
import app.meshmap.location.Navigator
import app.meshmap.map.MapCamera
import app.meshmap.markers.FileMarkerKits
import app.meshmap.markers.MarkerKits
import app.meshmap.net.OkHttpNet
import app.meshmap.preferences.UserPreferences
import app.meshmap.server.JournalCourier
import app.meshmap.server.PhoneInfo
import app.meshmap.server.PastVpn
import app.meshmap.server.ServerHttp
import app.meshmap.server.ServerLink
import app.meshmap.server.WebSocketServerLink
import app.meshmap.session.DeviceSession
import app.meshmap.session.GameSession
import app.meshmap.session.Presence
import app.meshmap.session.ServicePresence
import app.meshmap.shell.JournalExporter
import app.meshmap.update.GitHubUpdates
import app.meshmap.update.Updates
import app.meshmap.update.isOurUpdate
import app.meshmap.update.updatesHttp
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.map
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

/** Единственное место, где интерфейсы встречаются с теми, кто их выполняет. */
val appModule = module {
    single { CoroutineScope(SupervisorJob() + Dispatchers.Default) }

    single { DeviceInfo.of(androidContext()) }
    single { FileJournal(File(androidContext().filesDir, "journal").toOkioPath()) }
    single<Journal> { get<FileJournal>() }
    single {
        val journal = get<FileJournal>()
        // Папка указана в shared_files.xml.
        val file = File(androidContext().filesDir, "journal/shared/meshmap-журнал.txt").toOkioPath()
        JournalExporter {
            withContext(Dispatchers.IO) {
                try {
                    journal.export(file).toString()
                } catch (_: IOException) {
                    null
                }
            }
        }
    }

    single<Radio> { BleRadio(androidContext(), get()) }
    single<Navigator> { GpsNavigator(androidContext(), get()) }
    single<Presence> { ServicePresence(androidContext(), get()) }
    single {
        val phone = get<DeviceInfo>()
        val http = ServerHttp(OkHttpClient(), get())
        WebSocketServerLink(http.usual, PhoneInfo(phone.device, phone.system, phone.app), get(), get(), http.bypass)
    }
    single { PastVpn() }
    single<ServerLink> { get<WebSocketServerLink>() }
    single(createdAtStart = true) { JournalCourier(get(), get(), get()) }
    single<IncomingMaps>(createdAtStart = true) {
        val session = get<GameSession>()
        val folder = File(androidContext().filesDir, "from-server")
        MapCourier(folder.toOkioPath(), get<WebSocketServerLink>(), get(), session.snapshot.map { it?.game }, session::request, get(), get())
    }
    single(createdAtStart = true) { MapNotification(androidContext(), get(), get()) }
    single(createdAtStart = true) { DownloadNotification(androidContext(), get(), get()) }
    // Сразу при запуске: если система перезапустила службу, игра должна продолжиться и без экрана.
    single<GameSession>(createdAtStart = true) {
        val database = androidContext().getDatabasePath("meshmap.db")
        val openEngine = {
            database.parentFile?.mkdirs()
            RustEngine(database, SystemClock::elapsedRealtime)
        }
        DeviceSession(openEngine, get(), get(), get(), get(), get(), get())
    }

    single {
        val context = androidContext()
        UserPreferences(PreferenceDataStoreFactory.create { context.preferencesDataStoreFile("settings") })
    }
    single { FileMaps(File(androidContext().filesDir, "maps").toOkioPath(), ::readMbTiles, get()) }
    single<MyMaps> { get<FileMaps>() }
    single<MarkerKits> { FileMarkerKits(File(androidContext().filesDir, "markers").toOkioPath(), get()) }
    single {
        val context = androidContext()
        // Папка указана в shared_files.xml.
        val folder = File(context.cacheDir, "update").toOkioPath()
        GitHubUpdates(updatesHttp(OkHttpClient()), get<DeviceInfo>().app, folder, get()) { context.isOurUpdate(it.toFile()) }
    }
    single<Updates> { get<GitHubUpdates>() }
    single<PlaceSearch> {
        // Общедоступный сервер поиска бывает медленным.
        val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
        OpenStreetMapSearch(OkHttpNet(client), get<DeviceInfo>().app)
    }
    single { TileLibrary(androidContext(), get(), get<DeviceInfo>().app) }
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
