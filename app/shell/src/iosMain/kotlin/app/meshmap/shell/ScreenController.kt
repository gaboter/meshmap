@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package app.meshmap.shell

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.staticCFunction
import platform.UIKit.UIInterfaceOrientationMask
import platform.UIKit.UIInterfaceOrientationMaskAllButUpsideDown
import platform.UIKit.UIInterfaceOrientationMaskLandscape
import platform.UIKit.UIInterfaceOrientationMaskPortrait
import platform.UIKit.UIRectEdgeAll
import platform.UIKit.UIViewAutoresizingFlexibleHeight
import platform.UIKit.UIViewAutoresizingFlexibleWidth
import platform.UIKit.UIViewController
import platform.UIKit.UIWindowSceneGeometryPreferencesIOS
import platform.UIKit.addChildViewController
import platform.UIKit.didMoveToParentViewController
import platform.UIKit.setNeedsUpdateOfSupportedInterfaceOrientations
import platform.objc.class_addMethod
import platform.objc.object_getClass
import platform.objc.sel_registerName

/**
 * Обёртка вокруг экрана Compose: прячет строку состояния и полоску внизу и умеет держать экран одной стороной.
 * Должна быть корневым контроллером окна: остальных система об этом не спрашивает.
 */
public class ScreenController(private val content: UIViewController) : UIViewController(nibName = null, bundle = null) {

    init {
        // Эти методы лежат в категориях UIKit, а их Kotlin переопределить не даёт. Поэтому добавляем их в свой класс сами.
        answer("supportedInterfaceOrientations", "Q16@0:8", staticCFunction { _: COpaquePointer?, _: COpaquePointer? -> orientations }.reinterpret())
        answer("prefersHomeIndicatorAutoHidden", "B16@0:8", staticCFunction { _: COpaquePointer?, _: COpaquePointer? -> true }.reinterpret())
        // Случайное движение от края карты не сворачивает игру: первое только показывает полоску, как на Android.
        answer("preferredScreenEdgesDeferringSystemGestures", "Q16@0:8", staticCFunction { _: COpaquePointer?, _: COpaquePointer? -> UIRectEdgeAll }.reinterpret())
    }

    override fun viewDidLoad() {
        super.viewDidLoad()
        addChildViewController(content)
        content.view.setFrame(view.bounds)
        content.view.autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
        view.addSubview(content.view)
        content.didMoveToParentViewController(this)
    }

    override fun prefersStatusBarHidden(): Boolean = true

    /** См. [app.meshmap.feature.game.DeviceControls.holdScreen]. */
    internal fun hold(landscape: Boolean?) {
        orientations = when (landscape) {
            true -> UIInterfaceOrientationMaskLandscape
            false -> UIInterfaceOrientationMaskPortrait
            null -> UIInterfaceOrientationMaskAllButUpsideDown
        }
        setNeedsUpdateOfSupportedInterfaceOrientations()
        view.window?.windowScene?.requestGeometryUpdateWithPreferences(UIWindowSceneGeometryPreferencesIOS(orientations), errorHandler = null)
    }

    private fun answer(question: String, types: String, function: CPointer<CFunction<() -> Unit>>) {
        class_addMethod(object_getClass(this), sel_registerName(question), function, types)
    }
}

/** Экран у приложения один, а функция для системы не может помнить, о каком контроллере речь. */
private var orientations: UIInterfaceOrientationMask = UIInterfaceOrientationMaskAllButUpsideDown
