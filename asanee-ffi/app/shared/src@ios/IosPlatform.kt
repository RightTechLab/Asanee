package com.asanee.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import com.asanee.ffi.Theme
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.coroutines.suspendCancellableCoroutine
import platform.AVFoundation.AVAuthorizationStatusAuthorized
import platform.AVFoundation.AVAuthorizationStatusNotDetermined
import platform.AVFoundation.AVCaptureConnection
import platform.AVFoundation.AVCaptureDevice
import platform.AVFoundation.AVCaptureDeviceInput
import platform.AVFoundation.AVCaptureMetadataOutput
import platform.AVFoundation.AVCaptureMetadataOutputObjectsDelegateProtocol
import platform.AVFoundation.AVCaptureOutput
import platform.AVFoundation.AVCaptureSession
import platform.AVFoundation.AVCaptureVideoPreviewLayer
import platform.AVFoundation.AVLayerVideoGravityResizeAspectFill
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.AVMetadataMachineReadableCodeObject
import platform.AVFoundation.AVMetadataObjectTypeQRCode
import platform.AVFoundation.authorizationStatusForMediaType
import platform.AVFoundation.requestAccessForMediaType
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSDate
import platform.Foundation.NSError
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSURL
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.LocalAuthentication.LAContext
import platform.LocalAuthentication.LAErrorPasscodeNotSet
import platform.LocalAuthentication.LAPolicyDeviceOwnerAuthentication
import platform.UIKit.UIAccessibilityIsReduceMotionEnabled
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.UIKit.UIApplicationWillResignActiveNotification
import platform.UIKit.UIColor
import platform.UIKit.UIPasteboard
import platform.UIKit.UIPasteboardOptionExpirationDate
import platform.UIKit.UIView
import platform.UIKit.UIViewAutoresizingFlexibleHeight
import platform.UIKit.UIViewAutoresizingFlexibleWidth
import platform.UIKit.UIUserInterfaceStyle
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UniformTypeIdentifiers.UTTypeUTF8PlainText
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNUserNotificationCenter
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_global_queue
import platform.darwin.dispatch_get_main_queue
import kotlin.coroutines.resume

@OptIn(ExperimentalForeignApi::class)
class IosPlatform : Platform {
    override val closingStopsNotices = true
    override val reduceMotion get() = UIAccessibilityIsReduceMotionEnabled()
    private var asking = false

    override suspend fun authenticate(reason: String): Auth {
        val context = LAContext()
        val problem = memScoped {
            val error = alloc<ObjCObjectVar<NSError?>>()
            if (context.canEvaluatePolicy(LAPolicyDeviceOwnerAuthentication, error.ptr)) null else error.value?.code ?: 0
        }
        if (problem != null) return if (problem == LAErrorPasscodeNotSet) Auth.NotSetUp else Auth.Refused
        asking = true
        return try {
            suspendCancellableCoroutine { answer ->
                context.evaluatePolicy(LAPolicyDeviceOwnerAuthentication, localizedReason = reason) { ok, _ ->
                    dispatch_async(dispatch_get_main_queue()) { answer.resume(if (ok) Auth.Passed else Auth.Refused) }
                }
            }
        } finally {
            asking = false
        }
    }

    override suspend fun allowNotices(): Boolean {
        // The question makes the app inactive, as Face ID does.
        asking = true
        return try {
            suspendCancellableCoroutine { answer ->
                val kinds = UNAuthorizationOptionAlert or UNAuthorizationOptionSound
                UNUserNotificationCenter.currentNotificationCenter().requestAuthorizationWithOptions(kinds) { ok, _ ->
                    dispatch_async(dispatch_get_main_queue()) { answer.resume(ok) }
                }
            }
        } finally {
            asking = false
        }
    }

    /** iosApp looks whenever the app is left, and reads the setting then. */
    override fun watchIncome(on: Boolean) = Unit

    override fun showTheme(theme: Theme) {
        val style = when (theme) {
            Theme.SYSTEM -> UIUserInterfaceStyle.UIUserInterfaceStyleUnspecified
            Theme.LIGHT -> UIUserInterfaceStyle.UIUserInterfaceStyleLight
            Theme.DARK -> UIUserInterfaceStyle.UIUserInterfaceStyleDark
        }
        UIApplication.sharedApplication.connectedScenes.filterIsInstance<UIWindowScene>().flatMap { it.windows }
            .forEach { (it as UIWindow).overrideUserInterfaceStyle = style }
    }

    override fun copy(text: String, expiresAt: Long?) {
        val options = if (expiresAt == null) emptyMap() else
            mapOf<Any?, Any>(UIPasteboardOptionExpirationDate to NSDate.dateWithTimeIntervalSince1970(expiresAt.toDouble()))
        UIPasteboard.generalPasteboard.setItems(listOf(mapOf(UTTypeUTF8PlainText.identifier to text)), options)
    }

    private var pasted: Long? = null

    override fun paste(): String? = UIPasteboard.generalPasteboard.run { pasted = changeCount; string }

    // By its count, because reading the text again would ask the user for permission again.
    override fun clearPasted() = UIPasteboard.generalPasteboard.run { if (changeCount == pasted) items = emptyList<Any>() }

    override fun openUrl(url: String) {
        NSURL.URLWithString(url)?.let { UIApplication.sharedApplication.openURL(it, emptyMap<Any?, Any>(), null) }
    }

    override fun openAppSettings() = openUrl(UIApplicationOpenSettingsURLString)

    /** iOS has no switch for screenshots; [coverWhenInactive] keeps every screen out of the app switcher. */
    override fun setSecret(on: Boolean) = Unit

    /**
     * Hides the app before iOS takes the app switcher's picture. A native view, because Compose may not draw another
     * frame once the app is leaving. Face ID also makes the app inactive, and there it stays visible.
     */
    fun coverWhenInactive(controller: UIViewController) {
        val cover = UIView().apply {
            autoresizingMask = UIViewAutoresizingFlexibleWidth or UIViewAutoresizingFlexibleHeight
        }
        val center = NSNotificationCenter.defaultCenter
        fun hide() {
            val page = Palette.Page
            cover.backgroundColor = UIColor(red = page.red.toDouble(), green = page.green.toDouble(), blue = page.blue.toDouble(), alpha = 1.0)
            cover.setFrame(controller.view.bounds)
            controller.view.addSubview(cover)
        }
        center.addObserverForName(UIApplicationWillResignActiveNotification, null, null) { if (!asking) hide() }
        // Going home from Face ID does not make the app inactive a second time.
        center.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, null) { hide() }
        center.addObserverForName(UIApplicationDidBecomeActiveNotification, null, null) { cover.removeFromSuperview() }
    }

    @Composable
    override fun Camera(modifier: Modifier, onText: (String) -> Unit, onProblem: (CameraProblem) -> Unit) {
        var granted by remember { mutableStateOf(false) }
        val report by rememberUpdatedState(onProblem)
        LaunchedEffect(Unit) {
            if (AVCaptureDevice.defaultDeviceWithMediaType(AVMediaTypeVideo) == null) return@LaunchedEffect report(CameraProblem.Missing)
            granted = when (AVCaptureDevice.authorizationStatusForMediaType(AVMediaTypeVideo)) {
                AVAuthorizationStatusAuthorized -> true
                AVAuthorizationStatusNotDetermined -> suspendCancellableCoroutine { answer ->
                    AVCaptureDevice.requestAccessForMediaType(AVMediaTypeVideo) { ok -> dispatch_async(dispatch_get_main_queue()) { answer.resume(ok) } }
                }
                else -> false
            }
            if (!granted) report(CameraProblem.Denied)
        }
        if (!granted) return
        val read by rememberUpdatedState(onText)
        val camera = remember { CameraView { read(it) } }
        UIKitView(factory = { camera }, modifier = modifier)
        DisposableEffect(camera) {
            camera.start()
            onDispose { camera.stop() }
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
private class CameraView(private val onText: (String) -> Unit) :
    UIView(frame = CGRectMake(0.0, 0.0, 0.0, 0.0)), AVCaptureMetadataOutputObjectsDelegateProtocol {
    private val session = AVCaptureSession()
    private val preview = AVCaptureVideoPreviewLayer(session = session).apply { videoGravity = AVLayerVideoGravityResizeAspectFill }

    init {
        layer.addSublayer(preview)
        val input = AVCaptureDevice.defaultDeviceWithMediaType(AVMediaTypeVideo)?.let { AVCaptureDeviceInput.deviceInputWithDevice(it, error = null) }
        val output = AVCaptureMetadataOutput()
        if (input != null && session.canAddInput(input) && session.canAddOutput(output)) {
            session.addInput(input)
            session.addOutput(output)
            output.setMetadataObjectsDelegate(this, queue = dispatch_get_main_queue())
            // The output knows which types the session can read only once it is part of it.
            output.metadataObjectTypes = listOf(AVMetadataObjectTypeQRCode)
        }
    }

    override fun layoutSubviews() {
        super.layoutSubviews()
        preview.frame = bounds
    }

    // Both block for a while, so Apple says to call them off the main queue.
    fun start() = dispatch_async(dispatch_get_global_queue(0L, 0u)) { session.startRunning() }
    fun stop() = dispatch_async(dispatch_get_global_queue(0L, 0u)) { session.stopRunning() }

    override fun captureOutput(output: AVCaptureOutput, didOutputMetadataObjects: List<*>, fromConnection: AVCaptureConnection) {
        didOutputMetadataObjects.filterIsInstance<AVMetadataMachineReadableCodeObject>().firstNotNullOfOrNull { it.stringValue }?.let(onText)
    }
}
