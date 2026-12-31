package app.meshmap.files

import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
        val stage = window ?: open() ?: return
        val root = stage.rootViewController ?: return
        // Второе быстрое нажатие.
        if (root.presentedViewController != null) return
        this.listener = listener
        root.presentViewController(controller, animated = true, completion = null)
    }

    private fun open(): UIWindow? {
        val application = UIApplication.sharedApplication
        val scenes = application.connectedScenes.filterIsInstance<UIWindowScene>()
        val scene = scenes.find { it.activationState == UISceneActivationStateForegroundActive } ?: scenes.firstOrNull() ?: return null
        val before = scene.windows.filterIsInstance<UIWindow>().find { it.isKeyWindow() }
        val stage = UIWindow(windowScene = scene).apply {
            backgroundColor = UIColor.clearColor
            // Окно диалогов Compose стоит на единицу выше предупреждений.
            windowLevel = UIWindowLevelAlert + 2
            rootViewController = UIViewController(nibName = null, bundle = null)
            // Без этого в поиске по файлам не печатались бы буквы.
            makeKeyAndVisible()
        }
        window = stage
        scope.launch {
            // Экран закрывают и кнопкой, и жестом, и о жесте система сообщает не всегда. Поэтому смотрим сами.
            do delay(CHECK_MS) while (stage.rootViewController?.presentedViewController != null)
            stage.setHidden(true)
            stage.rootViewController = null
            window = null
            listener = null
            before?.makeKeyWindow()
        }
        return stage
    }

    private const val CHECK_MS = 200L
}
