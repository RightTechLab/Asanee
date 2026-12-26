package com.asanee.app

import android.Manifest
import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.asanee.ffi.Theme
import com.google.zxing.BinaryBitmap
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executors
import kotlin.coroutines.resume

/** Outlives any one activity, as [AppState] does; `activity` is the one on screen. */
class AndroidPlatform(private val context: Context, private val watch: (Boolean) -> Unit) : Platform {
    var activity: FragmentActivity? = null
        set(value) {
            field = value
            // Since Android 13 the app switcher alone can be told to show nothing.
            if (Build.VERSION.SDK_INT >= 33) value?.setRecentsScreenshotEnabled(false)
            protect()
        }
    private var secret = false
    private var question: Pair<FragmentActivity, CancellableContinuation<Auth>>? = null

    /** An activity that goes for good takes its prompt along, and nothing else would answer. */
    fun closed(host: FragmentActivity) {
        if (activity === host) activity = null
        question?.takeIf { it.first === host && it.second.isActive }?.second?.resume(Auth.Refused)
    }

    override val closingStopsNotices = false
    override val reduceMotion get() = !ValueAnimator.areAnimatorsEnabled()

    override suspend fun authenticate(reason: String): Auth {
        val host = activity ?: return Auth.Refused
        val allowed = BIOMETRIC_WEAK or DEVICE_CREDENTIAL
        when (BiometricManager.from(context).canAuthenticate(allowed)) {
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED, BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> return Auth.NotSetUp
        }
        return suspendCancellableCoroutine { answer ->
            question = host to answer
            fun reply(auth: Auth) { if (answer.isActive) answer.resume(auth) }
            val prompt = BiometricPrompt(host, ContextCompat.getMainExecutor(context), object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = reply(Auth.Passed)

                override fun onAuthenticationError(code: Int, message: CharSequence) =
                    reply(if (code == BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL || code == BiometricPrompt.ERROR_NO_BIOMETRICS) Auth.NotSetUp else Auth.Refused)
            })
            prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle(t("ยืนยันว่าเป็นคุณ", "Confirm it's you")).setSubtitle(reason).setAllowedAuthenticators(allowed).build())
            answer.invokeOnCancellation { prompt.cancelAuthentication() }
        }
    }

    override suspend fun allowNotices(): Boolean {
        val shown = NotificationManagerCompat.from(context)
        val host = activity
        if (shown.areNotificationsEnabled() || Build.VERSION.SDK_INT < 33 || host == null) return shown.areNotificationsEnabled()
        return suspendCancellableCoroutine { answer ->
            var ask: ActivityResultLauncher<String>? = null
            ask = host.activityResultRegistry.register("notices", RequestPermission()) { ok ->
                ask?.unregister()
                if (answer.isActive) answer.resume(ok)
            }
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun watchIncome(on: Boolean) = watch(on)

    override fun showTheme(theme: Theme) {
        val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) {
            when (theme) {
                Theme.SYSTEM -> it.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
                Theme.LIGHT -> false
                Theme.DARK -> true
            }
        }
        activity?.enableEdgeToEdge(style, style)
    }

    private val clipboard get() = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    // An address or a bill is made to be handed out, so neither is marked sensitive. Android cannot expire a clip.
    override fun copy(text: String, expiresAt: Long?) = clipboard.setPrimaryClip(ClipData.newPlainText(t("อัสนี", "Asanee"), text))

    private var pasted: Long? = null

    // By its time, because reading the text again would tell the user so again.
    override fun clearPasted() {
        if (pasted == null || clipboard.primaryClipDescription?.timestamp != pasted) return
        if (Build.VERSION.SDK_INT >= 28) clipboard.clearPrimaryClip() else clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
    }

    override fun paste(): String? = clipboard.primaryClip?.also { pasted = it.description.timestamp }?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()

    private fun open(intent: Intent) {
        // A phone may have no browser at all.
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    override fun openUrl(url: String) = open(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    override fun openAppSettings() = open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))

    override fun setSecret(on: Boolean) {
        secret = on
        protect()
    }

    private fun protect() {
        val flag = if (secret || Build.VERSION.SDK_INT < 33) WindowManager.LayoutParams.FLAG_SECURE else 0
        activity?.window?.setFlags(flag, WindowManager.LayoutParams.FLAG_SECURE)
    }

    @Composable
    override fun Camera(modifier: Modifier, onText: (String) -> Unit, onProblem: (CameraProblem) -> Unit) {
        val local = LocalContext.current
        var granted by remember { mutableStateOf(local.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
        val report by rememberUpdatedState(onProblem)
        val ask = rememberLauncherForActivityResult(RequestPermission()) { ok -> if (ok) granted = true else report(CameraProblem.Denied) }
        LaunchedEffect(Unit) {
            if (!local.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) report(CameraProblem.Missing)
            else if (!granted) ask.launch(Manifest.permission.CAMERA)
        }
        if (!granted) return
        val owner = LocalLifecycleOwner.current
        val read by rememberUpdatedState(onText)
        // A TextureView, so the frame draws over the picture on every device.
        val view = remember { PreviewView(local).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
        AndroidView(factory = { view }, modifier = modifier)
        DisposableEffect(owner) {
            val decoder = Executors.newSingleThreadExecutor()
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            analysis.setAnalyzer(decoder) { frame ->
                val text = frame.use(::decode)
                if (text != null) view.post { read(text) }
            }
            val pending = ProcessCameraProvider.getInstance(local)
            var gone = false
            var bound: ProcessCameraProvider? = null
            pending.addListener({
                if (gone) return@addListener
                runCatching {
                    val provider = pending.get()
                    bound = provider
                    val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                    provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                }.onFailure { report(CameraProblem.Missing) }
            }, ContextCompat.getMainExecutor(local))
            onDispose {
                gone = true
                bound?.unbindAll()
                decoder.shutdown()
            }
        }
    }
}

private fun decode(frame: ImageProxy): String? {
    val plane = frame.planes[0]
    val bytes = ByteArray(plane.buffer.remaining()).also { plane.buffer.get(it) }
    val source = PlanarYUVLuminanceSource(bytes, plane.rowStride, frame.height, 0, 0, frame.width, frame.height, false)
    return try {
        QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text
    } catch (_: ReaderException) {
        null
    }
}
