package com.asanee.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import com.asanee.ffi.Backend
import com.asanee.ffi.Language
import com.asanee.ffi.PayOutcome
import com.asanee.ffi.Pocket
import com.asanee.ffi.Theme
import kotlin.test.Test
import kotlin.test.assertTrue

private const val SERVER = "https://lnbits.example.com"
private const val HOST = "lnbits.example.com"
private val STUDY = Screen.Edit(null, "เรียนต่อ", "book", 5, "300000", "study", check = NameCheck.Free)

private class State(
    val key: String,
    val core: () -> FakeCore = { FakeCore(lnbitsBook(), nwcBook()) },
    val slow: Boolean = false,
    val go: Phone.() -> Unit = {},
)

private fun held() = FakeCore(lnbitsBook(), nwcBook()).apply { outcome = PayOutcome.Checking; pay(SHOP.ticket, 4_200, "d") }
private fun none() = FakeCore()
private fun order(from: String = "d") = Screen.Confirm(from, SHOP, 4_200)
private fun result(outcome: PayOutcome, fee: Long, order: Screen.Confirm? = null) =
    Screen.PayResult(SHOP.name, "d", 4_200, fee, "paid", outcome, order)

/** Every state the design draws, under the name it has there. */
private val STATES = listOf(
    State("start", ::none),
    State("server", ::none) { app.push(Screen.Server("lnbits.example.com")) },
    State("login", ::none) { app.push(Screen.Login(SERVER, username = "somchai", password = "example-pass")) },
    State("tfa", ::none) { app.push(Screen.Code(SERVER, null, "ticket")) },
    State("imp", ::none) { app.push(Screen.Import("ticket", core.importPreview("ticket"), setOf("x"))) },
    State("connected") { app.push(Screen.Connected) },
    State("token", ::none) { app.push(Screen.Token(SERVER, null)) },
    State("connect", ::none) { app.push(Screen.Nwc()) },
    State("connecting", ::none) { app.push(Screen.Connecting(Backend.LNBITS)) },
    State("badPass", ::none) { app.push(Screen.Login(SERVER, username = "somchai", problem = LoginProblem.WrongPassword)) },
    State("badCode", ::none) { app.push(Screen.Code(SERVER, null, "ticket", "482913", wrong = true)) },
    State("lateCode", ::none) { app.push(Screen.Login(SERVER, username = "somchai", problem = LoginProblem.CodeExpired)) },
    State("need2fa", ::none) { app.push(Screen.TwoFactorMissing(SERVER)) },
    State("connectErr", { none().apply { errors["checkServer"] = com.asanee.ffi.AsaneeException.Unreachable(HOST) } }) {
        app.push(Screen.Server("lnbits.example.com")); app.checkServer()
    },
    State("expired", { FakeCore(lnbitsBook(), nwcBook()).apply { expired = true } }),
    State("relog", { FakeCore(lnbitsBook(), nwcBook()).apply { expired = true } }) { app.push(Screen.Login(HOST, "a1", "somchai")) },
    State("locked", { FakeCore(lnbitsBook()).apply { stored = stored.copy(lockOnOpen = true) } }),
    State("home"),
    State("empty", { FakeCore(lnbitsBook().apply { loose = 1_300_000; pockets = emptyList(); txs = emptyList() }) }),
    State("loading", { FakeCore(lnbitsBook()).apply { refreshedAt = null } }, slow = true),
    State("offline", { FakeCore(lnbitsBook()).apply { errors["refresh"] = com.asanee.ffi.AsaneeException.Unreachable(HOST) } }),
    State("drag") { pickUpLoose() },
    State("checking", ::held),
    State("wallet") { app.openPocket("t") },
    State("noaddr") { app.openPocket("e") },
    State("notx", { FakeCore(lnbitsBook().apply { pockets += Pocket("n", "เรียนต่อ", 0, 300_000, "book", 5u, "study@example.com") }) }) { app.openPocket("n") },
    State("create") { app.push(STUDY) },
    State("look") { app.push(STUDY.copy(dressing = true)) },
    State("editOld") { app.openEdit("t") },
    State("taken") { app.push(Screen.Edit(null, "เที่ยวญี่ปุ่น", "case", 2, address = "travel", check = NameCheck.Taken)) },
    State("move") { app.push(Screen.Move(LOOSE, "t", Amount("20000"))) },
    State("moveShort") { app.push(Screen.Move("d", "t", Amount("60000"))) },
    State("pick") { app.push(Screen.Move("d", "t")); app.sheet = Sheet.Pick(PickFor.MoveTo) },
    State("recv") { app.openReceive("t") },
    State("recvNo") { app.openReceive("e") },
    State("recvAmt") { app.push(Screen.Receive("t", true, Amount("10000"))) },
    State("invoice") { app.push(Screen.Invoice("t", core.makeInvoice("t", 10_000))) },
    State("got", { FakeCore(lnbitsBook().apply { add("t", 10_000) }) }) { app.push(Screen.Received("t", 10_000)) },
    State("scan") { app.openScan() },
    State("paste") { app.push(Screen.Paste("d", "somying@example.com")) },
    State("payAmt") { app.push(Screen.PayAmount("d", FRIEND, Amount("5000"))) },
    State("confirm") { app.push(order()) },
    State("confirmShort") { app.push(Screen.Confirm("d", FRIEND, 50_000)) },
    State("auth") { app.push(order()); app.sheet = Sheet.Authenticate },
    State("ok") { app.push(result(PayOutcome.Paid(5), 5)) },
    State("fail") { app.push(result(PayOutcome.Failed("no_route"), 0, order())) },
    State("wait", ::held) { app.push(result(PayOutcome.Checking, 13)) },
    State("hist") { app.openHistory() },
    State("histNone") { app.push(Screen.History(2026, 12, "e", com.asanee.ffi.TxKind.OUT)) },
    State("set", { FakeCore(lnbitsBook(), nwcBook()).apply { stored = stored.copy(lockOnOpen = true) } }) { app.unlock(); app.push(Screen.Settings) },
    State("accts") { app.push(Screen.Settings); app.sheet = Sheet.Accounts },
    State("hidden") { app.hidden = true },
    // Not in the design: what an NWC account shows instead of addresses, and the questions added around it.
    State("extra-nwc", { FakeCore(nwcBook().apply { loose = -1_200 }) }),
    State("extra-nwcPocket", { FakeCore(nwcBook()) }) { app.openPocket("s") },
    State("extra-nwcReceive", { FakeCore(nwcBook()) }) { app.openReceive("s") },
    State("extra-nwcCreate", { FakeCore(nwcBook()) }) { app.openCreate() },
    State("extra-checkingMove", { FakeCore(lnbitsBook()).apply { movesUnsure = true; moveSats("d", "t", 1_000) } }) { app.openChecking(app.snapshot!!.checking[0]) },
    State("extra-checkingTx", ::held) { app.openPocket("d") },
    State("extra-delete") { app.openEdit("t"); app.sheet = Sheet.DeletePocket },
    State("extra-disconnect") { app.push(Screen.Settings); app.sheet = Sheet.Disconnect },
    State("extra-setEnd") { refuseNotices() },
    State("extra-baht", { FakeCore(lnbitsBook()).apply { stored = stored.copy(bahtFirst = true) } }),
    State("extra-noRate", { FakeCore(lnbitsBook()).apply { rate = 0.0 } }),
    State("extra-noCamera") { platform.cameraProblem = CameraProblem.Denied; app.openScan() },
)

@OptIn(ExperimentalTestApi::class)
private fun Phone.refuseNotices() {
    platform.noticesAllowed = false
    app.push(Screen.Settings)
    app.setNotify(true)
    ui.waitForIdle()
    ui.onNodeWithText(t("มืด", "Dark")).performScrollTo()
}

@OptIn(ExperimentalTestApi::class)
internal fun Phone.pickUpLoose() {
    ui.onNodeWithText(t("เงินที่ยังไม่จัดกระเป๋า", "Unsorted")).performTouchInput {
        down(center)
        advanceEventTime(700)
        moveBy(Offset(1f, 1f))
    }
    ui.waitForIdle()
    ui.onNodeWithText("เก็บเที่ยว").performTouchInput { moveTo(Offset(center.x, center.y + 60)) }
}

@OptIn(ExperimentalTestApi::class)
class DesignStatesTest {
    private fun walk(folder: String, width: Int, height: Int, fontScale: Float, theme: Theme = Theme.DARK, language: Language = Language.THAI) {
        val found = mutableListOf<String>()
        STATES.forEach { state ->
            // A picture without its name says little, so each failure carries it.
            runCatching {
                phone(state.core().apply { stored = stored.copy(theme = theme, language = language) }, width, height, fontScale, state.slow) {
                    state.go(this)
                    ui.waitForIdle()
                    shoot(folder + state.key)
                    ui.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach { audit(it, width * 2f) { text -> found += "${state.key}: $text" } }
                    net.release()
                }
            }.onFailure { found += "${state.key}: $it" }
        }
        assertTrue(found.isEmpty(), found.distinct().joinToString("\n", "\n"))
    }

    /** Reports what runs past the side of the screen, text that is cut, and buttons under 48 dp. */
    private fun audit(node: SemanticsNode, screen: Float, report: (String) -> Unit) {
        val config = node.config
        val name = config.getOrNull(SemanticsProperties.Text)?.joinToString() ?: config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() ?: "node ${node.id}"
        val left = node.positionInWindow.x
        val scrollsSideways = config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null
        if (left < -1 || left + node.size.width > screen + 1) report("'$name' runs from $left to ${left + node.size.width} of $screen")
        if (config.getOrNull(SemanticsActions.OnClick) != null && (node.size.height < 95 || node.size.width < 95)) report("'$name' is only ${node.size.width / 2} by ${node.size.height / 2} dp")
        val layouts = mutableListOf<TextLayoutResult>()
        config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
        layouts.firstOrNull()?.let { text ->
            val typed = config.getOrNull(SemanticsProperties.EditableText) != null
            val lost = text.getLineEnd(text.lineCount - 1, visibleEnd = true) < text.layoutInput.text.trimEnd().length
            if (!typed && name.isNotBlank() && (lost || text.size.height > node.size.height + 1 || node.size.width == 0)) report("'$name' is cut")
        }
        if (!scrollsSideways) node.children.forEach { audit(it, screen, report) }
    }

    @Test fun asDrawn() = walk("", 390, 800, 1f)
    @Test fun narrow() = walk("narrow/", 360, 640, 1f)
    @Test fun largeText() = walk("large/", 360, 740, 1.6f)
    @Test fun light() = walk("light/", 390, 800, 1f, Theme.LIGHT)
    @Test fun english() = walk("en/", 390, 800, 1f, Theme.LIGHT, Language.ENGLISH)
    @Test fun englishNarrow() = walk("en-narrow/", 360, 640, 1f, language = Language.ENGLISH)
    @Test fun englishLargeText() = walk("en-large/", 360, 740, 1.6f, language = Language.ENGLISH)
    @Test fun tablet() = walk("tablet/", 820, 1100, 1f)
}
