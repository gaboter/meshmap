package app.meshmap.android

import android.view.Choreographer
import androidx.activity.ComponentActivity
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/**
 * Обходит ошибку MIUI 13 (Android 12), из-за которой экран остаётся пустым до первого касания.
 *
 * Пока у окна нет поверхности, MIUI ставит кадры анимации в очередь, но не запускает, а потом про них забывает
 * (`ChoreographerInjectorStubImpl.disableAnimation`). Compose уже попросил кадр и ждёт его вечно.
 * Любой новый запрос, когда поверхность готова, разбирает всю очередь. На других телефонах это один лишний кадр.
 */
internal fun ComponentActivity.wakeFramesOnStart() {
    lifecycle.addObserver(object : DefaultLifecycleObserver {
        override fun onStart(owner: LifecycleOwner) {
            window.decorView.doOnPreDraw { Choreographer.getInstance().postFrameCallback { } }
        }
    })
}
