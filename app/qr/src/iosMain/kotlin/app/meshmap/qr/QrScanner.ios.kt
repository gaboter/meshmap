package app.meshmap.qr

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.meshmap.design.openAppSettings
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readValue
import platform.AVFoundation.AVAuthorizationStatusAuthorized
import platform.AVFoundation.AVAuthorizationStatusNotDetermined
import platform.AVFoundation.AVCaptureConnection
import platform.AVFoundation.AVCaptureDevice
import platform.AVFoundation.AVCaptureDeviceInput
import platform.AVFoundation.AVCaptureMetadataOutput
import platform.AVFoundation.AVCaptureMetadataOutputObjectsDelegateProtocol
import platform.AVFoundation.AVCaptureOutput
import platform.AVFoundation.AVCaptureSession
import platform.AVFoundation.AVCaptureSessionPreset1920x1080
import platform.AVFoundation.AVCaptureVideoOrientation
import platform.AVFoundation.AVCaptureVideoOrientationLandscapeLeft
import platform.AVFoundation.AVCaptureVideoOrientationLandscapeRight
import platform.AVFoundation.AVCaptureVideoOrientationPortrait
import platform.AVFoundation.AVCaptureVideoPreviewLayer
import platform.AVFoundation.AVLayerVideoGravityResizeAspectFill
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.AVMetadataMachineReadableCodeObject
import platform.AVFoundation.AVMetadataObjectTypeQRCode
import platform.AVFoundation.authorizationStatusForMediaType
import platform.AVFoundation.requestAccessForMediaType
import platform.CoreGraphics.CGRectZero
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.QuartzCore.CATransaction
import platform.UIKit.UIDevice
import platform.UIKit.UIDeviceOrientationDidChangeNotification
import platform.UIKit.UIInterfaceOrientationLandscapeLeft
import platform.UIKit.UIInterfaceOrientationLandscapeRight
import platform.UIKit.UIView
import platform.darwin.NSEC_PER_MSEC
import platform.darwin.NSObject
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.dispatch_after
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_queue_create
import platform.darwin.dispatch_time

@Composable
public actual fun QrScanner(onCode: (String) -> Unit, modifier: Modifier) {
    val currentOnCode by rememberUpdatedState(onCode)
    UIKitView(
        factory = { CameraView { currentOnCode(it) } },
        modifier = modifier,
        onRelease = { it.close() },
        properties = UIKitInteropProperties(isInteractive = false, isNativeAccessibilityEnabled = false),
    )
}

/** Картинка с камеры на весь вид. Пока приложение свёрнуто, камеру останавливает и потом запускает сама система. */
@OptIn(ExperimentalForeignApi::class)
private class CameraView(onCode: (String) -> Unit) : UIView(frame = CGRectZero.readValue()) {
    private val session = AVCaptureSession()
    private val preview = AVCaptureVideoPreviewLayer(session = session).apply { videoGravity = AVLayerVideoGravityResizeAspectFill }

    /** Система держит его слабой ссылкой. */
    private val reader = CodeReader(onCode)

    /** Камера включается долго, экран ждать не должен. */
    private val worker = dispatch_queue_create("app.meshmap.camera", null)

    private val turns: Any

    init {
        layer.addSublayer(preview)
        val device = UIDevice.currentDevice
        device.beginGeneratingDeviceOrientationNotifications()
        // Когда телефон переворачивают с одного бока на другой, размер вида не меняется и layoutSubviews не вызывается.
        turns = NSNotificationCenter.defaultCenter.addObserverForName(UIDeviceOrientationDidChangeNotification, device, NSOperationQueue.mainQueue) {
            dispatch_after(dispatch_time(DISPATCH_TIME_NOW, TURN_MS * NSEC_PER_MSEC.toLong()), dispatch_get_main_queue()) { turnPicture() }
        }
        dispatch_async(worker) {
            setUp()
            session.startRunning()
            // Связь с камерой у слоя появляется только теперь.
            dispatch_async(dispatch_get_main_queue()) { turnPicture() }
        }
    }

    override fun layoutSubviews() {
        super.layoutSubviews()
        // Без этого картинка догоняла бы край экрана.
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        preview.setFrame(bounds)
        CATransaction.commit()
        turnPicture()
    }

    fun close() {
        NSNotificationCenter.defaultCenter.removeObserver(turns)
        UIDevice.currentDevice.endGeneratingDeviceOrientationNotifications()
        preview.session = null
        dispatch_async(worker) { session.stopRunning() }
    }

    private fun setUp() {
        val camera = AVCaptureDevice.defaultDeviceWithMediaType(AVMediaTypeVideo) ?: return
        val input = AVCaptureDeviceInput.deviceInputWithDevice(camera, error = null) ?: return
        val output = AVCaptureMetadataOutput()
        session.beginConfiguration()
        // Код отряда плотный, мелкой картинки для него мало.
        if (session.canSetSessionPreset(AVCaptureSessionPreset1920x1080)) session.sessionPreset = AVCaptureSessionPreset1920x1080
        if (session.canAddInput(input)) session.addInput(input)
        if (session.canAddOutput(output)) {
            session.addOutput(output)
            output.setMetadataObjectsDelegate(reader, dispatch_get_main_queue())
            // Пока камеры нет в сеансе, этот список пуст, и чужой тип уронил бы приложение.
            if (AVMetadataObjectTypeQRCode in output.availableMetadataObjectTypes) output.metadataObjectTypes = listOf(AVMetadataObjectTypeQRCode)
        }
        session.commitConfiguration()
    }

    private fun turnPicture() {
        val connection = preview.connection ?: return
        val orientation = pictureOrientation() ?: return
        if (connection.supportsVideoOrientation && connection.videoOrientation != orientation) connection.videoOrientation = orientation
    }

    private fun pictureOrientation(): AVCaptureVideoOrientation? = when (window?.windowScene?.interfaceOrientation) {
        null -> null
        UIInterfaceOrientationLandscapeLeft -> AVCaptureVideoOrientationLandscapeLeft
        UIInterfaceOrientationLandscapeRight -> AVCaptureVideoOrientationLandscapeRight
        else -> AVCaptureVideoOrientationPortrait
    }
}

/** Экран поворачивается чуть позже самого телефона. */
private const val TURN_MS = 500L

private class CodeReader(private val onCode: (String) -> Unit) : NSObject(), AVCaptureMetadataOutputObjectsDelegateProtocol {
    override fun captureOutput(output: AVCaptureOutput, didOutputMetadataObjects: List<*>, fromConnection: AVCaptureConnection) {
        didOutputMetadataObjects.firstNotNullOfOrNull { (it as? AVMetadataMachineReadableCodeObject)?.stringValue }?.let(onCode)
    }
}

@Composable
public actual fun rememberCameraAccess(): CameraAccess {
    var granted by remember { mutableStateOf(isCameraAllowed()) }
    LifecycleResumeEffect(Unit) {
        granted = isCameraAllowed()
        onPauseOrDispose {}
    }
    return CameraAccess(granted) {
        if (cameraStatus() == AVAuthorizationStatusNotDetermined) {
            AVCaptureDevice.requestAccessForMediaType(AVMediaTypeVideo) { allowed ->
                dispatch_async(dispatch_get_main_queue()) { granted = allowed }
            }
        } else {
            // Второй раз iPhone не спрашивает: остаётся только страница приложения в настройках.
            openAppSettings()
        }
    }
}

private fun cameraStatus() = AVCaptureDevice.authorizationStatusForMediaType(AVMediaTypeVideo)

private fun isCameraAllowed() = cameraStatus() == AVAuthorizationStatusAuthorized
