package app.meshmap.map

import android.content.Context
import okhttp3.Call
import org.maplibre.android.MapLibre
import org.maplibre.android.module.http.HttpRequestUtil
import org.maplibre.android.offline.OfflineManager

/** Все запросы карты идут через [client], и без интернета тоже: у него могут быть сохранённые плитки. */
public fun setUpMapNetwork(context: Context, client: Call.Factory) {
    MapLibre.getInstance(context)
    HttpRequestUtil.setOkHttpClient(client)
    MapLibre.setConnected(true)
    // Библиотека хранит плитки ещё и сама. Второе хранилище не нужно: оно отвечало бы вместо нашего.
    OfflineManager.getInstance(context).setMaximumAmbientCacheSize(0, null)
}
