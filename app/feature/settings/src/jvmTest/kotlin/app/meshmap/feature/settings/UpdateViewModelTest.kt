package app.meshmap.feature.settings

import app.meshmap.update.Checked
import app.meshmap.update.Downloaded
import app.meshmap.update.Release
import app.meshmap.update.Updates
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class UpdateViewModelTest {
    private val release = Release("0.3.0", "https://example.test/a.apk", 10, sha256 = null)
    private val updates = FakeUpdates()
    private val model = UpdateViewModel(updates)

    private fun test(block: suspend () -> Unit) = runBlocking { withTimeout(5_000) { block() } }

    private suspend fun reach(state: UpdateState) = assertEquals(state, model.state.first { it == state })

    @Test
    fun `Второе нажатие не проверяет ещё раз`() = test {
        model.check()
        model.check()
        updates.checked.complete(Checked.Found(release))
        reach(UpdateState.Found(release))
        assertEquals(1, updates.checks)
    }

    @Test
    fun `После отмены окно не возвращается`() = test {
        model.download(release)
        val progress = updates.progress.await()
        progress(0.5f)
        reach(UpdateState.Downloading(release, 0.5f))
        model.dismiss()
        progress(0.6f)
        assertEquals(UpdateState.Idle, model.state.value)
    }

    @Test
    fun `Без интернета проверку можно повторить`() = test {
        updates.checked.complete(Checked.NoAnswer)
        model.check()
        reach(UpdateState.NoAnswer)
        updates.checked = CompletableDeferred(Checked.Latest)
        model.check()
        reach(UpdateState.Latest)
        assertEquals(2, updates.checks)
    }

    @Test
    fun `Крестик у скачивания оставляет окно и предлагает скачать снова`() = test {
        model.download(release)
        val progress = updates.progress.await()
        model.cancelDownload()
        progress(0.6f)
        assertEquals(UpdateState.Found(release), model.state.value)
    }

    @Test
    fun `Неудачное скачивание можно повторить`() = test {
        model.download(release)
        updates.downloaded.complete(Downloaded.Failed)
        reach(UpdateState.Failed(release, broken = false))
        updates.downloaded = CompletableDeferred(Downloaded.Ready("a.apk"))
        model.download(release)
        reach(UpdateState.Ready("a.apk"))
    }

    @Test
    fun `Скачанное ставится после разрешения, даже если приложение перезапустилось`() = test {
        model.continueInstall(allowed = false)
        reach(UpdateState.NotAllowed)
        model.continueInstall()
        reach(UpdateState.Ready("saved.apk"))
    }
}

private class FakeUpdates : Updates {
    override val installed = "0.2.0"
    var checked = CompletableDeferred<Checked>()
    val progress = CompletableDeferred<(Float) -> Unit>()
    var downloaded = CompletableDeferred<Downloaded>()
    var checks = 0

    override suspend fun check(): Checked {
        checks++
        return checked.await()
    }

    override suspend fun download(release: Release, onProgress: (Float) -> Unit): Downloaded {
        progress.complete(onProgress)
        return downloaded.await()
    }

    override suspend fun ready() = "saved.apk"
}
