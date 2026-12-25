package com.asanee.app

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSProcessInfo
import platform.Foundation.create
import platform.Foundation.writeToFile

/** The app on a fake phone. The design's 390 by 844, less the 44 its status bar takes. */
@OptIn(ExperimentalTestApi::class)
class Phone(val ui: ComposeUiTest, val core: FakeCore, val platform: FakePlatform, val net: HeldDispatcher, val app: AppState)

@OptIn(ExperimentalTestApi::class)
fun phone(
    core: FakeCore = FakeCore(lnbitsBook(), nwcBook()),
    width: Int = 390,
    height: Int = 800,
    fontScale: Float = 1f,
    slow: Boolean = false,
    test: suspend Phone.() -> Unit,
) = runSkikoComposeUiTest(Size(width * 2f, height * 2f), Density(2f, fontScale)) {
    val platform = FakePlatform()
    val net = HeldDispatcher()
    val app = AppState(core, platform, CoroutineScope(Dispatchers.Unconfined), net) { NOW }
    net.held = slow
    setContent { App(app) }
    waitForIdle()
    Phone(this, core, platform, net, app).test()
}

@OptIn(ExperimentalForeignApi::class, ExperimentalTestApi::class)
fun Phone.shoot(name: String) {
    val environment = NSProcessInfo.processInfo.environment
    val dir = (environment["ASANEE_SHOTS"] ?: environment["SIMCTL_CHILD_ASANEE_SHOTS"]) as String? ?: return
    val bytes = Image.makeFromBitmap(ui.onRoot().captureToImage().asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)!!.bytes
    NSFileManager.defaultManager.createDirectoryAtPath("$dir/$name".substringBeforeLast('/'), true, null, null)
    bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()).writeToFile("$dir/$name.png", true) }
}
