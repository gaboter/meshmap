package app.meshmap.files

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import platform.UIKit.UIApplication
import platform.UIKit.UIColor
import platform.UIKit.UISceneActivationStateForegroundActive
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowLevelAlert
import platform.UIKit.UIWindowScene

/**
 * Показывает системные экраны: выбор файла и «Поделиться».
 *
 * Диалоги Compose живут в своём окне поверх главного. Показанное из главного окна оказалось бы под ними,
 * а показанное из их окна исчезло бы вместе с диалогом. Поэтому здесь отдельное окно, выше обоих.
 */
internal object Stage {
    private val scope = MainScope()
    private var window: UIWindow? = null

    /** Система держит своих слушателей слабыми ссылками. */
    private var listener: Any? = null

    fun show(controller: UIViewController, listener: Any? = null) {
        // Второе быстрое нажатие.
        if (window != null) return
        val before = keyWindow()
        val stage = open() ?: return
        val root = checkNotNull(stage.rootViewController)
        window = stage
        this.listener = listener
        scope.launch {
            // Новое окно должно сначала встать на экран, иначе показать из него ничего нельзя.
            delay(SETTLE_MS)
            val shown = CompletableDeferred<Unit>()
            root.presentViewController(controller, animated = true) { shown.complete(Unit) }
            withTimeoutOrNull(OPENING_MS) { shown.await() }
            // Экран закрывают и кнопкой, и жестом, и о жесте система сообщает не всегда. Поэтому смотрим сами.
            while (root.presentedViewController != null) delay(CHECK_MS)
            stage.setHidden(true)
            stage.rootViewController = null
            window = null
            this@Stage.listener = null
            before?.makeKeyWindow()
        }
    }

    private fun open(): UIWindow? {
        val scene = scene() ?: return null
        return UIWindow(windowScene = scene).apply {
            backgroundColor = UIColor.clearColor
            // Окно диалогов Compose стоит на единицу выше предупреждений.
            windowLevel = UIWindowLevelAlert + 2
            rootViewController = UIViewController(nibName = null, bundle = null)
            // Без этого в поиске по файлам не печатались бы буквы.
            makeKeyAndVisible()
        }
    }

    private fun scene(): UIWindowScene? {
        val scenes = UIApplication.sharedApplication.connectedScenes.filterIsInstance<UIWindowScene>()
        return scenes.find { it.activationState == UISceneActivationStateForegroundActive } ?: scenes.firstOrNull()
    }

    private fun keyWindow() = scene()?.windows?.filterIsInstance<UIWindow>()?.find { it.isKeyWindow() }

    private const val SETTLE_MS = 50L
    private const val OPENING_MS = 5_000L
    private const val CHECK_MS = 200L
}
