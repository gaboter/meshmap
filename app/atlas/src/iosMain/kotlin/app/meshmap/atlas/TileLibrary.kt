package app.meshmap.atlas

import androidx.sqlite.driver.NativeSQLiteDriver
import app.meshmap.geo.Coverage
import app.meshmap.net.Http
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import okio.Path
import okio.Path.Companion.toPath
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileProtectionKey
import platform.Foundation.NSFileProtectionNone
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDefaults
import platform.Foundation.NSUserDomainMask

/** Плитки карты: база в телефоне и сервер. [http] нужен только для скачивания областей. */
public class TileLibrary(http: Http, scope: CoroutineScope, version: String) {
    private val store = SqliteTiles(NativeSQLiteDriver(), tilesFolder() / "tiles.db")
    private val network = MapNetwork(
        store, http, "meshmap/$version", scope,
        cacheFolder = NSURL.fileURLWithPath((systemFolder(NSCachesDirectory) / "tiles").toString(), isDirectory = true),
    )

    public val regions: OfflineMaps = RegionLoader(store, network, Settings, scope)

    /** Через него ходит в интернет сама карта. */
    public val requests: MapRequests get() = network
    public val coverage: Coverage get() = network

    private object Settings : TileSettings {
        private const val SAVE_VIEWED = "tiles.save_viewed"

        override var saveViewed: Boolean
            get() = NSUserDefaults.standardUserDefaults.boolForKey(SAVE_VIEWED)
            set(on) = NSUserDefaults.standardUserDefaults.setBool(on, SAVE_VIEWED)
    }
}

private fun systemFolder(kind: NSSearchPathDirectory): Path =
    (NSSearchPathForDirectoriesInDomains(kind, NSUserDomainMask, expandTilde = true).first() as String).toPath()

/**
 * Карту можно скачать заново, поэтому в копию iCloud она не идёт. Секретов в ней нет, а нужна она и на заблокированном
 * телефоне, поэтому защита с неё снята: новые файлы берут её у папки.
 */
@OptIn(ExperimentalForeignApi::class)
private fun tilesFolder(): Path = (systemFolder(NSApplicationSupportDirectory) / "tiles").also { folder ->
    folder.makeFolder()
    NSFileManager.defaultManager.setAttributes(mapOf(NSFileProtectionKey to NSFileProtectionNone), folder.toString(), null)
    NSURL.fileURLWithPath(folder.toString(), isDirectory = true).setResourceValue(NSNumber(bool = true), NSURLIsExcludedFromBackupKey, null)
}
