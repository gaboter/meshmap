package app.meshmap.android

import android.app.Application
import app.meshmap.atlas.TileLibrary
import app.meshmap.journal.FileJournal
import app.meshmap.journal.recordCrashes
import app.meshmap.journal.recordStart
import app.meshmap.map.setUpMapNetwork
import app.meshmap.server.watchNetwork
import app.meshmap.shell.shareMyColor
import app.meshmap.update.GitHubUpdates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.koin.android.ext.android.get
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin

class MeshmapApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidContext(this@MeshmapApplication)
            modules(appModule)
        }
        get<FileJournal>().apply {
            recordCrashes()
            recordStart(this@MeshmapApplication, get())
        }
        get<CoroutineScope>().launch { shareMyColor(get(), get()) }
        get<CoroutineScope>().launch { get<GitHubUpdates>().cleanUp() }
        watchNetwork(this, get(), get())
        setUpMapNetwork(this, get<TileLibrary>().client)
    }
}
