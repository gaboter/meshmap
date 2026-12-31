@file:OptIn(ExperimentalForeignApi::class)

package app.meshmap.location

import app.meshmap.geo.Pose
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import platform.CoreMotion.CMAttitudeReferenceFrameXTrueNorthZVertical
import platform.CoreMotion.CMDeviceMotion
import platform.CoreMotion.CMMotionManager
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSProcessInfo
import platform.UIKit.UIApplication
import platform.UIKit.UIInterfaceOrientation
import platform.UIKit.UIInterfaceOrientationLandscapeLeft
import platform.UIKit.UIInterfaceOrientationLandscapeRight
import platform.UIKit.UIInterfaceOrientationPortraitUpsideDown
import platform.UIKit.UISceneActivationStateForegroundActive
import platform.UIKit.UIWindowScene

/** Рассказывает, как телефон повёрнут в пространстве. Работает в главном потоке. */
internal class Compass(
    /** Новое положение и сколько секунд прошло с прошлого. */
    private val onPose: (Pose, seconds: Double) -> Unit,
) {
    private val motion = CMMotionManager().apply { deviceMotionUpdateInterval = PERIOD_S }

    private var running = false
    private var measuredS = 0.0
    private var heardAt: Double? = null

    /** Датчика нет, или система перестала его слушать. */
    val isSilent get() = heardAt.let { it == null || NSProcessInfo.processInfo.systemUptime - it > SILENCE_S }

    /** Север здесь сразу истинный: поправку iOS берёт по месту, поэтому без места компас не запустится. */
    fun run(needed: Boolean) {
        if (running == needed || !motion.isDeviceMotionAvailable()) return
        running = needed
        if (!needed) return motion.stopDeviceMotionUpdates()
        motion.startDeviceMotionUpdatesUsingReferenceFrame(
            CMAttitudeReferenceFrameXTrueNorthZVertical,
            NSOperationQueue.mainQueue,
        ) { state, _ -> if (state != null) onMotion(state) else run(false) }
    }

    private fun onMotion(state: CMDeviceMotion) {
        // Последние показания доходят и после остановки.
        if (!running) return
        val seconds = state.timestamp - measuredS
        measuredS = state.timestamp
        heardAt = NSProcessInfo.processInfo.systemUptime
        val attitude = state.attitude.rotationMatrix.useContents { doubleArrayOf(m11, m12, m13, m21, m22, m23, m31, m32, m33) }
        onPose(Pose(eastNorthUp(attitude), imageTop(interfaceOrientation())), seconds)
    }

    private fun interfaceOrientation(): UIInterfaceOrientation? {
        val scenes = UIApplication.sharedApplication.connectedScenes.filterIsInstance<UIWindowScene>()
        return (scenes.find { it.activationState == UISceneActivationStateForegroundActive } ?: scenes.firstOrNull())?.interfaceOrientation
    }

    private companion object {
        /** Чтобы стрелка шла за телефоном плавно. */
        const val PERIOD_S = 0.06
        const val SILENCE_S = 3.0
    }
}

/**
 * У какого края телефона верх картинки. Стороны в названиях iOS про то, где оказался низ телефона с кнопкой
 * «Домой»: у положенного набок влево он справа, это [UIInterfaceOrientationLandscapeRight], а вверху правый край.
 */
internal fun imageTop(orientation: UIInterfaceOrientation?): Pose.Edge = when (orientation) {
    UIInterfaceOrientationLandscapeRight -> Pose.Edge.Right
    UIInterfaceOrientationPortraitUpsideDown -> Pose.Edge.Bottom
    UIInterfaceOrientationLandscapeLeft -> Pose.Edge.Left
    else -> Pose.Edge.Top
}
