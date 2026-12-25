package com.asanee.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.delay

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun App(app: AppState) = AsaneeTheme(app.prefs.theme) {
    // Here as well as in AppState, because the phone's own language can change while the process lives.
    speak(app.prefs.language)
    LaunchedEffect(app.prefs.theme) { app.platform.showTheme(app.prefs.theme) }
    LaunchedEffect(app.prefs.notify) { app.platform.watchIncome(app.prefs.notify) }
    LifecycleStartEffect(app) {
        app.onForeground()
        onStopOrDispose { app.onBackground() }
    }
    // Being offline blocks paying, so the app looks for the way back by itself.
    LaunchedEffect(app.offline) {
        while (app.offline) {
            delay(15_000)
            app.refresh()
        }
    }
    val top = app.top
    val secret = !app.locked && (top is Screen.Login || top is Screen.Code || top is Screen.Token || top is Screen.Nwc)
    LaunchedEffect(secret) { app.platform.setSecret(secret) }
    BackHandler(app.canGoBack && !app.locked) { app.back() }
    Box(Modifier.fillMaxSize().background(Palette.Page)) {
        if (app.locked) return@Box LockedScreen(app)
        val sheet = app.sheet
        // An open sheet is all a screen reader may reach.
        Box(if (sheet == null) Modifier else Modifier.clearAndSetSemantics { }) {
            val saved = rememberSaveableStateHolder()
            saved.SaveableStateProvider("${app.stack.size} ${top::class.simpleName}") { Show(app, top) }
        }
        when (sheet) {
            null -> Unit
            is Sheet.Pick -> PickSheet(app, sheet.use)
            Sheet.Authenticate -> AuthSheet(app)
            Sheet.DeletePocket -> DeleteSheet(app)
            Sheet.Accounts -> AccountsSheet(app)
            Sheet.Disconnect -> DisconnectSheet(app)
        }
        ToastBar(app, Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun Show(app: AppState, screen: Screen) = when (screen) {
    is Screen.Start -> StartScreen(app, screen)
    is Screen.Server -> ServerScreen(app, screen)
    is Screen.Login -> LoginScreen(app, screen)
    is Screen.Code -> CodeScreen(app, screen)
    is Screen.Token -> TokenScreen(app, screen)
    is Screen.TwoFactorMissing -> TwoFactorMissingScreen(app, screen)
    is Screen.Import -> ImportScreen(app, screen)
    is Screen.Nwc -> NwcScreen(app, screen)
    is Screen.Connecting -> ConnectingScreen(app, screen)
    is Screen.ConnectFailed -> ConnectFailedScreen(app, screen)
    Screen.Connected -> ConnectedScreen(app)
    Screen.Home -> HomeScreen(app)
    is Screen.Pocket -> PocketScreen(app, screen)
    is Screen.Edit -> if (screen.dressing) DressScreen(app, screen) else EditScreen(app, screen)
    is Screen.Move -> MoveScreen(app, screen)
    is Screen.Receive -> ReceiveScreen(app, screen)
    is Screen.Invoice -> InvoiceScreen(app, screen)
    is Screen.Received -> ReceivedScreen(app, screen)
    is Screen.Scan -> ScanScreen(app, screen)
    is Screen.Paste -> PasteScreen(app, screen)
    is Screen.PayAmount -> PayAmountScreen(app, screen)
    is Screen.Confirm -> ConfirmScreen(app, screen)
    is Screen.Paying -> PayingScreen(app, screen)
    is Screen.PayResult -> PayResultScreen(app, screen)
    is Screen.History -> HistoryScreen(app, screen)
    Screen.Settings -> SettingsScreen(app)
}

@Composable
private fun ToastBar(app: AppState, modifier: Modifier) {
    val toast = app.toast ?: return
    LaunchedEffect(toast) {
        delay(2600)
        if (app.toast === toast) app.toast = null
    }
    Box(
        modifier.padding(16.dp, 0.dp, 16.dp, 122.dp).widthIn(max = PageWidth).fillMaxWidth().background(Palette.Text, rounded(26))
            .heightIn(min = 52.dp).padding(18.dp, 12.dp).announced(),
        Alignment.Center,
    ) { Text(toast.text, color = Palette.Page, style = type(16, Bold), textAlign = TextAlign.Center) }
}
