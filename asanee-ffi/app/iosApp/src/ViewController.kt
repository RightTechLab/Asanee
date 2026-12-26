package com.asanee.ios

import androidx.compose.ui.uikit.OnFocusBehavior
import androidx.compose.ui.window.ComposeUIViewController
import com.asanee.app.App
import com.asanee.app.AppDirs
import com.asanee.app.AppState
import com.asanee.app.IosPlatform
import com.asanee.app.KeychainSecrets
import com.asanee.ffi.Asanee
import platform.Foundation.NSFileManager

/** One for the process: opening the ledger again would take a payment being sent for one that was cut off. */
internal val core: Asanee by lazy {
    val (path, secrets) = "${AppDirs.data}/asanee.db" to KeychainSecrets()
    if (!NSFileManager.defaultManager.fileExistsAtPath(path)) secrets.removeAll()
    Asanee.open(path, secrets)
}

fun ViewController(): platform.UIKit.UIViewController {
    val platform = IosPlatform()
    val app = AppState(core, platform)
    // The pages already leave room for the keyboard, so nothing should also push them up.
    return ComposeUIViewController(configure = { onFocusBehavior = OnFocusBehavior.DoNothing }) { App(app) }.also(platform::coverWhenInactive)
}
