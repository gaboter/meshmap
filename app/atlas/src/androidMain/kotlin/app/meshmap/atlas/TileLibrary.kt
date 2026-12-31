package app.meshmap.atlas

import android.content.Context
import app.meshmap.geo.Coverage
import java.io.File
import kotlinx.coroutines.CoroutineScope
import okhttp3.Call

/** Плитки карты: база в телефоне и сервер. */
public class TileLibrary(context: Context, scope: CoroutineScope, version: String) {
    private val store = TileStore(context)
    private val network = TileNetwork(store, File(context.cacheDir, "tiles"), "meshmap/$version")

    public val regions: OfflineMaps = RegionLoader(store, network, Settings(context), scope)

    /** Через него ходит в интернет сама карта. */
    public val client: Call.Factory get() = network.client
    public val coverage: Coverage get() = network

    private class Settings(context: Context) : TileSettings {
        private val stored = context.getSharedPreferences("tiles", Context.MODE_PRIVATE)

        override var saveViewed: Boolean
            get() = stored.getBoolean(SAVE_VIEWED, false)
            set(on) = stored.edit().putBoolean(SAVE_VIEWED, on).apply()
    }

    private companion object {
        const val SAVE_VIEWED = "save_viewed"
    }
}
