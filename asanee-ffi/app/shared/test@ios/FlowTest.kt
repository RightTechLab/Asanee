package com.asanee.app

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import com.asanee.ffi.AsaneeException
import com.asanee.ffi.Income
import com.asanee.ffi.Language
import com.asanee.ffi.PayOutcome
import com.asanee.ffi.Theme
import kotlinx.coroutines.CompletableDeferred
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class FlowTest {
    private fun Phone.find(text: String) = ui.onAllNodesWithText(text).onFirst()
    private fun Phone.tap(text: String) { find(text).performClick(); ui.waitForIdle() }
    private fun Phone.tapIcon(label: String) { ui.onNodeWithContentDescription(label).performClick(); ui.waitForIdle() }
    private fun Phone.type(field: String, text: String) {
        ui.onNode(hasSetTextAction() and hasContentDescription(field)).performTextReplacement(text)
        ui.waitForIdle()
    }
    private fun Phone.key(digits: String) = digits.forEach { tap(it.toString()) }
    private fun Phone.sees(text: String) = ui.onAllNodesWithText(text, substring = true).onFirst().assertIsDisplayed()
    private fun Phone.lacks(text: String) = assertEquals(0, ui.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size, "'$text' is on screen")
    private fun Phone.wait(ms: Long) { ui.mainClock.advanceTimeBy(ms); ui.waitForIdle() }

    // Connecting

    private fun Phone.signIn() {
        tap("ต่อไป")
        type("ที่อยู่เซิร์ฟเวอร์", "lnbits.example.com")
        tap("ต่อไป")
        type("ชื่อผู้ใช้", "somchai")
        type("รหัสผ่าน", "example-pass")
        tap("เข้าสู่ระบบ")
    }

    @Test
    fun connectsWithACodeAndImports() = phone(FakeCore()) {
        signIn()
        type("ใส่รหัส 6 หลัก", "482913")
        tap("ยืนยัน")
        tap("ทดสอบ")
        tap("นำเข้า 5 กระเป๋า")
        sees("เชื่อมต่อแล้ว")
        tap("ดูกระเป๋าของฉัน")
        sees("เก็บเที่ยว")
        assertEquals(listOf("d", "t", "h", "e", "g"), core.book.pockets.map { it.id })
    }

    @Test
    fun connectsWithoutACode() = phone(FakeCore().apply { needsCode = false }) {
        signIn()
        sees("เลือกกระเป๋าที่จะนำเข้า")
    }

    @Test
    fun leavingALoginCancelsIt() = phone(FakeCore()) {
        signIn()
        assertIs<Screen.Code>(app.top)
        assertFalse("cancelLogin" in core.calls)
        app.back()
        assertIs<Screen.Login>(app.top)
        assertEquals(1, core.calls.count { it == "cancelLogin" })
    }

    @Test
    fun aLoginAnsweredAfterLeavingIsCancelled() = phone(FakeCore()) {
        app.push(Screen.Login("https://lnbits.example.com", username = "somchai", password = "example-pass"))
        net.held = true
        app.login()
        app.back()
        net.release()
        ui.waitForIdle()
        assertIs<Screen.Login>(app.top)
        assertTrue("cancelLogin" in core.calls)
    }

    @Test
    fun aFinishedLoginIsNotCancelled() = phone(FakeCore()) {
        signIn()
        type("ใส่รหัส 6 หลัก", "482913")
        tap("ยืนยัน")
        tap("นำเข้า 6 กระเป๋า")
        sees("เชื่อมต่อแล้ว")
        app.back()
        assertFalse("cancelLogin" in core.calls)
    }

    @Test
    fun wrongPasswordStaysOnTheForm() = phone(FakeCore().apply { errors["login"] = AsaneeException.WrongPassword() }) {
        signIn()
        sees("ชื่อผู้ใช้หรือรหัสผ่านไม่ถูก")
        assertEquals("", (app.top as Screen.Login).password)
        assertTrue(platform.secret, "a password form can be captured")
    }

    @Test
    fun wrongCodeAsksAgain() = phone(FakeCore().apply { errors["submitCode"] = AsaneeException.WrongCode() }) {
        signIn()
        type("ใส่รหัส 6 หลัก", "111111")
        tap("ยืนยัน")
        sees("รหัสไม่ถูก")
    }

    @Test
    fun expiredCodeGoesBackToThePassword() = phone(FakeCore().apply { errors["submitCode"] = AsaneeException.CodeExpired() }) {
        signIn()
        type("ใส่รหัส 6 หลัก", "111111")
        tap("ยืนยัน")
        assertIs<Screen.Login>(app.top)
        sees("รหัสหมดเวลาแล้ว")
    }

    @Test
    fun plainHttpIsRefused() = phone(FakeCore()) {
        app.push(Screen.Server("http://lnbits.example.com"))
        ui.waitForIdle()
        tap("ต่อไป")
        sees("ที่อยู่นี้ไม่ปลอดภัย")
        assertFalse("checkServer" in core.calls)
    }

    @Test
    fun expiredSessionConnectsAgain() = phone(FakeCore(lnbitsBook()).apply { expired = true; needsCode = false }) {
        tap("การเชื่อมต่อหมดอายุ")
        type("ชื่อผู้ใช้", "somchai")
        type("รหัสผ่าน", "example-pass")
        tap("เข้าสู่ระบบ")
        assertTrue("renewSession" in core.calls)
        lacks("การเชื่อมต่อหมดอายุ")
    }

    // Pockets

    @Test
    fun createKeepsOneDraftAcrossBothSteps() = phone {
        tap("สร้างกระเป๋า")
        find("ต่อไป").assertIsNotEnabled()
        type("ชื่อกระเป๋า", "เรียนต่อ")
        type("Lightning address", "study")
        find("ต่อไป").assertIsNotEnabled()
        wait(700)
        type("เป้าหมาย", "300000")
        tap("ต่อไป")
        tapIcon("หนังสือ")
        tap("คราม")
        app.back()
        ui.waitForIdle()
        sees("เรียนต่อ")
        sees("study")
        assertFalse("createPocket" in core.calls, "going between the steps must not save")
        tap("ต่อไป")
        tap("สร้างกระเป๋า")
        val made = core.book.pockets.last()
        assertEquals(listOf<Any?>("เรียนต่อ", "book", 5u, 300_000L, "study@example.com"), listOf(made.name, made.icon, made.color, made.goal, made.address))
        assertEquals(Screen.Home, app.top)
    }

    @Test
    fun addressTakenWhileTypingBlocksTheStep() = phone {
        tap("สร้างกระเป๋า")
        type("ชื่อกระเป๋า", "เที่ยวญี่ปุ่น")
        type("Lightning address", "travel")
        wait(700)
        sees("มีคนใช้แล้ว ลอง travel2026")
        find("ต่อไป").assertIsNotEnabled()
    }

    @Test
    fun addressTakenOnSaveReturnsToTheFirstStep() = phone {
        core.errors["createPocket"] = AsaneeException.AddressTaken()
        app.push(Screen.Edit(null, "เรียนต่อ", "book", 5, "300000", "study", check = NameCheck.Free, dressing = true))
        ui.waitForIdle()
        tap("สร้างกระเป๋า")
        sees("มีคนใช้แล้ว")
        val draft = app.top as Screen.Edit
        assertEquals(listOf<Any>("เรียนต่อ", "book", 5, "300000", "study", false), listOf(draft.name, draft.icon, draft.color, draft.goal, draft.address, draft.dressing))
    }

    @Test
    fun existingPocketSavesFromEitherStep() = phone {
        tap("เก็บเที่ยว")
        tapIcon("แก้กระเป๋า")
        tap("แต่งกระเป๋า")
        tap("ทราย")
        tap("บันทึก")
        assertEquals(0u, core.book.pockets[1].color)
        assertIs<Screen.Pocket>(app.top)
    }

    @Test
    fun deletingWithAnUnresolvedPaymentSaysWhy() = phone {
        core.errors["deletePocket"] = AsaneeException.AlreadyPaid()
        app.openEdit("t")
        ui.waitForIdle()
        tap("ลบกระเป๋า")
        ui.onAllNodesWithText("ลบกระเป๋า").onFirst().performClick()
        sees("กระเป๋านี้มีรายการที่กำลังตรวจสอบ")
    }

    // Moving

    @Test
    fun dragsLooseMoneyIntoAPocket() = phone {
        pickUpLoose()
        sees("ปล่อยเพื่อย้ายไปเก็บเที่ยว")
        ui.onRoot().performTouchInput { up() }
        ui.waitForIdle()
        assertEquals(Screen.Move(LOOSE, "t"), app.top)
        tap("ทั้งหมด")
        ui.onAllNodesWithText("ย้ายเงิน").fetchSemanticsNodes().let { assertTrue(it.size >= 2) }
        app.move()
        ui.waitForIdle()
        assertEquals(0, core.book.loose)
        assertEquals(275_000, core.book.pockets[1].balance)
    }

    @Test
    fun movesWithButtonsAlone() = phone {
        tap("เงินที่ยังไม่จัดกระเป๋า")
        tap("เลือกกระเป๋าปลายทาง")
        tap("ค่าบ้าน")
        key("500")
        app.move()
        ui.waitForIdle()
        assertEquals(640_500, core.book.pockets[2].balance)
        sees("ย้าย 500 sats ไปค่าบ้านแล้ว")
    }

    @Test
    fun anUnresolvedMoveIsNotCalledDone() = phone {
        core.movesUnsure = true
        app.push(Screen.Move("d", "t", Amount("500")))
        app.move()
        ui.waitForIdle()
        sees("กำลังตรวจสอบการย้าย 500 sats")
        tap("กำลังตรวจสอบ 500 sats อย่าเพิ่งย้ายซ้ำ")
        sees("อย่าเพิ่งย้ายซ้ำ")
        assertFalse("pay" in core.calls)
    }

    @Test
    fun cannotMoveMoreThanThereIs() = phone {
        app.push(Screen.Move("d", "t", Amount("60000")))
        ui.waitForIdle()
        sees("เงินไม่พอ ใช้จ่ายมี 48,500 sats")
        app.move()
        assertFalse("moveSats" in core.calls)
    }

    // Receiving

    @Test
    fun receivesByAddress() = phone {
        app.openReceive("t")
        ui.waitForIdle()
        ui.onNodeWithContentDescription("QR สำหรับรับเงินเข้าเก็บเที่ยว").assertIsDisplayed()
        tap("trip@example.com")
        assertEquals("trip@example.com", platform.clipboard)
        sees("คัดลอกแล้ว")
    }

    @Test
    fun receivesByInvoice() = phone {
        app.openReceive("t")
        ui.waitForIdle()
        tap("กำหนดจำนวน")
        key("5")
        tap("000")
        tap("สร้าง QR")
        sees("รอเงินเข้า")
        core.paidInvoice = true
        wait(3_100)
        sees("เงินเข้าแล้ว")
        sees("+5,000 sats")
    }

    // Paying

    private fun Phone.payTheShop() {
        tap("จ่าย")
        type("จ่ายให้ใคร", "lnbc42u1example")
        tap("ต่อไป")
        tap("ยืนยันจ่าย")
    }

    @Test
    fun pays() = phone {
        payTheShop()
        sees("จ่ายสำเร็จ")
        sees("5 sats")
        assertEquals(1, platform.asked)
        assertEquals(44_295, core.book.pockets[0].balance)
    }

    @Test
    fun paysAScannedAddress() = phone {
        tap("สแกน")
        platform.scan("somying@example.com")
        ui.waitForIdle()
        key("700")
        tap("ต่อไป")
        tap("ยืนยันจ่าย")
        sees("จ่ายสำเร็จ")
    }

    @Test
    fun aFailedPaymentCanBeSentAgain() = phone {
        core.outcome = PayOutcome.Failed("")
        payTheShop()
        sees("จ่ายให้ ร้านกาแฟปากซอย ไม่ได้ในตอนนี้")
        sees("เงินยังอยู่ครบ")
        core.outcome = PayOutcome.Paid(5)
        tap("ลองจ่ายอีกครั้ง")
        tap("ยืนยันจ่าย")
        sees("จ่ายสำเร็จ")
    }

    @Test
    fun anUnknownOutcomeOffersOnlyARecheck() = phone {
        core.outcome = PayOutcome.Checking
        payTheShop()
        sees("อย่าเพิ่งจ่ายซ้ำ")
        sees("ค่าธรรมเนียมไม่เกิน 13 sats")
        lacks("ลองจ่ายอีกครั้ง")
        core.errors["recheck"] = AsaneeException.Unreachable("lnbits.example.com")
        tap("เช็กผลอีกครั้ง")
        sees("อย่าเพิ่งจ่ายซ้ำ")
        core.errors.clear()
        core.outcome = PayOutcome.Failed("")
        tap("เช็กผลอีกครั้ง")
        sees("จ่ายไม่สำเร็จ")
        lacks("ลองจ่ายอีกครั้ง")
        assertEquals(1, core.calls.count { it == "pay" })
    }

    @Test
    fun aTwinBeingCheckedBlocksPaying() = phone {
        core.outcome = PayOutcome.Checking
        payTheShop()
        tap("กลับหน้าหลัก")
        tap("จ่าย")
        type("จ่ายให้ใคร", "lnbc42u1example")
        tap("ต่อไป")
        sees("บิลนี้กำลังตรวจสอบอยู่")
        find("ยืนยันจ่าย").assertIsNotEnabled()
    }

    @Test
    fun aSpentTicketCannotBePaidAgain() = phone {
        core.errors["pay"] = AsaneeException.AlreadyPaid()
        payTheShop()
        sees("บิลนี้จ่ายไปแล้วหรือกำลังตรวจสอบอยู่")
        find("ยืนยันจ่าย").assertIsNotEnabled()
    }

    @Test
    fun aDoubleTapPaysOnce() = phone {
        core.stored = core.stored.copy(askBeforePay = false)
        app.changePrefs(core.stored)
        app.push(Screen.Confirm("d", SHOP, 4_200))
        ui.waitForIdle()
        net.held = true
        app.askToPay()
        app.askToPay()
        ui.waitForIdle()
        sees("กำลังจ่าย")
        // Leaving while it runs must not lose the answer.
        app.back()
        ui.waitForIdle()
        app.push(Screen.Settings)
        net.release()
        ui.waitForIdle()
        assertEquals(1, core.calls.count { it == "pay" })
        sees("จ่ายให้ ร้านกาแฟปากซอย สำเร็จ")
    }

    @Test
    fun refusedFaceDoesNotPay() = phone {
        platform.auth = Auth.Refused
        payTheShop()
        sees("ยืนยันว่าเป็นคุณ")
        assertFalse("pay" in core.calls)
    }

    @Test
    fun aPhoneWithoutALockSaysSo() = phone {
        platform.auth = Auth.NotSetUp
        payTheShop()
        sees("เครื่องนี้ยังไม่ได้ตั้งรหัส")
        assertFalse("pay" in core.calls)
        tap("เลิกถามก่อนจ่าย")
        tap("ยืนยันจ่าย")
        sees("จ่ายสำเร็จ")
    }

    @Test
    fun aShortPocketIsFilledAndThePaymentGoesOn() = phone {
        app.push(Screen.Confirm("d", FRIEND, 50_000))
        ui.waitForIdle()
        sees("เงินไม่พอ ขาดอีก 1,650 sats")
        find("ยืนยันจ่าย").assertIsNotEnabled()
        tap("ย้ายเงินมาเพิ่ม")
        app.move()
        ui.waitForIdle()
        find("ยืนยันจ่าย").assertIsEnabled()
        lacks("ขาดอีก")
    }

    // The rest

    @Test
    fun offlineKeepsBalancesAndBlocksMoney() = phone(FakeCore(lnbitsBook()).apply { errors["refresh"] = AsaneeException.Unreachable("lnbits.example.com") }) {
        sees("ออฟไลน์ · ยอดล่าสุดเมื่อ 17:40 น.")
        sees("1,300,000")
        listOf("จ่าย", "สแกน", "สร้างกระเป๋า", "เงินที่ยังไม่จัดกระเป๋า").forEach { tap(it); assertEquals(Screen.Home, app.top, it) }
        sees("ออฟไลน์อยู่")
        core.errors.clear()
        wait(15_100)
        lacks("ยอดล่าสุด")
    }

    @Test
    fun nwcNeverMentionsAddresses() = phone(FakeCore(nwcBook())) {
        tap("เงินทอนร้าน")
        lacks("Lightning address")
        tap("รับ")
        sees("สร้าง QR")
        lacks("ให้ใครก็โอนได้")
        app.home()
        app.openCreate()
        ui.waitForIdle()
        lacks("Lightning address")
    }

    @Test
    fun hidesBalances() = phone {
        tapIcon("ซ่อนยอดเงิน")
        lacks("1,300,000")
        lacks("48,500")
        tapIcon("แสดงยอดเงิน")
        sees("1,300,000")
    }

    @Test
    fun locksWhenLeft() = phone {
        core.stored = core.stored.copy(lockOnOpen = true)
        app.changePrefs(core.stored)
        app.onBackground()
        ui.waitForIdle()
        sees("อัสนีล็อกอยู่")
        lacks("1,300,000")
        tapIcon("ปลดล็อกด้วยใบหน้าหรือลายนิ้วมือ")
        sees("1,300,000")
    }

    private fun Phone.leaveWhileAsked(answer: Auth) {
        core.stored = core.stored.copy(lockOnOpen = true)
        app.changePrefs(core.stored)
        val prompt = CompletableDeferred<Auth>().also { platform.prompt = it }
        payTheShop()
        app.onBackground()
        prompt.complete(answer)
        ui.waitForIdle()
    }

    @Test
    fun locksWhenLeftDuringAPrompt() = phone {
        leaveWhileAsked(Auth.Refused)
        sees("อัสนีล็อกอยู่")
        assertFalse("pay" in core.calls)
    }

    @Test
    fun aPasscodePageIsNotLeaving() = phone {
        leaveWhileAsked(Auth.Passed)
        sees("จ่ายสำเร็จ")
    }

    @Test
    fun aPasscodeSetSinceIsAskedFor() = phone {
        core.stored = core.stored.copy(lockOnOpen = true)
        app.changePrefs(core.stored)
        app.onBackground()
        platform.auth = Auth.NotSetUp
        app.unlock()
        platform.auth = Auth.Refused
        app.openWithoutLock()
        ui.waitForIdle()
        sees("อัสนีล็อกอยู่")
        assertTrue(core.stored.lockOnOpen)
    }

    @Test
    fun aRateThatArrivesDropsWhatWasTyped() = phone(FakeCore(lnbitsBook()).apply {
        stored = stored.copy(bahtFirst = true)
        errors["btcThb"] = AsaneeException.Unreachable("rates")
    }) {
        app.push(Screen.PayAmount("d", FRIEND))
        ui.waitForIdle()
        key("500")
        sees("500")
        core.errors.clear()
        app.refresh()
        ui.waitForIdle()
        assertEquals(Amount(), (app.top as Screen.PayAmount).amount)
    }

    @Test
    fun aCancelledConnectionDoesNotBecomeTheOneInUse() = phone(FakeCore(lnbitsBook())) {
        app.push(Screen.Nwc())
        net.held = true
        app.connectNwc("nostr+walletconnect://x")
        app.back()
        net.release()
        ui.waitForIdle()
        assertEquals("a1", app.account?.id)
        assertEquals(0, core.current)
    }

    @Test
    fun aSlowServerIsSaidOnTheButtonThatWaits() = phone {
        app.push(Screen.Receive("d", byAmount = true))
        ui.waitForIdle()
        key("500")
        net.held = true
        tap("สร้าง QR")
        sees("กำลังสร้าง QR…")
        shoot("wait-invoice")
        // What is being sent cannot change any more.
        key("7")
        assertEquals(500L, (app.top as Screen.Receive).amount.typed)
        wait(4_100)
        sees("เซิร์ฟเวอร์ตอบช้า")
        shoot("wait-invoice-slow")
        net.release()
        ui.waitForIdle()
        assertIs<Screen.Invoice>(app.top)
        assertEquals(1, core.calls.count { it == "makeInvoice" })
    }

    @Test
    fun aPocketBeingMadeDoesNotTouchTheNextForm() = phone {
        val first = Screen.Edit(null, "ของขวัญ", dressing = true)
        app.push(first)
        ui.waitForIdle()
        net.held = true
        tap("สร้างกระเป๋า")
        sees("กำลังสร้างกระเป๋า…")
        shoot("wait-pocket")
        app.home()
        app.push(Screen.Edit(null, "อีกใบ"))
        net.release()
        ui.waitForIdle()
        assertEquals("อีกใบ", (app.top as Screen.Edit).name)
        sees("สร้างกระเป๋าของขวัญแล้ว")
    }

    @Test
    fun aTakenNameIsToldAfterLeavingTheForm() = phone {
        core.errors["createPocket"] = AsaneeException.AddressTaken()
        app.push(Screen.Edit(null, "ของขวัญ", dressing = true))
        net.held = true
        app.savePocket()
        app.home()
        net.release()
        ui.waitForIdle()
        sees("ชื่อนี้มีคนใช้แล้ว")
    }

    @Test
    fun deletingShowsProgressAndLeavesOtherScreensAlone() = phone {
        app.push(Screen.Edit("d", "เก็บเที่ยว"))
        app.askDelete()
        ui.waitForIdle()
        net.held = true
        app.deletePocket()
        ui.waitForIdle()
        sees("กำลังลบ…")
        shoot("wait-delete")
        app.home()
        app.push(Screen.Settings)
        net.release()
        ui.waitForIdle()
        assertIs<Screen.Settings>(app.top)
        sees("ลบแล้ว")
    }

    @Test
    fun filtersHistory() = phone {
        tapIcon("ประวัติรวม")
        sees("ร้านกาแฟปากซอย")
        ui.onAllNodesWithText("เข้า").onLast().performClick()
        ui.waitForIdle()
        lacks("ร้านกาแฟปากซอย")
        tapIcon("เดือนก่อน")
        sees("พฤศจิกายน 2569")
        ui.onNode(hasText("ฉุกเฉิน")).performScrollTo().performClick()
        sees("ไม่มีรายการแบบที่เลือก")
        tap("ล้างตัวกรอง")
        sees("ค่าอินเทอร์เน็ต")
    }

    @Test
    fun switchesToBahtAndBack() = phone {
        app.push(Screen.Move("d", "t"))
        ui.waitForIdle()
        app.swapUnit()
        ui.waitForIdle()
        key("60")
        sees("2,000 sats")
        app.move()
        assertEquals(217_000, core.book.pockets[1].balance)
    }

    // Settings

    @Test
    fun languageAndThemeChangeAtOnceAndStay() = phone {
        app.push(Screen.Settings)
        ui.waitForIdle()
        find("English").performScrollTo().performClick()
        ui.waitForIdle()
        find("Light").performScrollTo().performClick()
        ui.waitForIdle()
        sees("Appearance")
        lacks("ตั้งค่า")
        assertTrue(Palette.light)
        assertEquals(Theme.LIGHT, platform.shown)
        assertEquals(Language.ENGLISH to Theme.LIGHT, core.stored.language to core.stored.theme)
        app.home()
        ui.waitForIdle()
        sees("Unsorted")
        tapIcon("All history")
        sees("December 2026")
        sees("Today")
    }

    @Test
    fun noticesNeedThePhonesPermission() = phone {
        platform.noticesAllowed = false
        app.push(Screen.Settings)
        ui.waitForIdle()
        tap("แจ้งเมื่อเงินเข้า")
        sees("เครื่องนี้ปิดการแจ้งเตือนของอัสนีไว้")
        assertFalse(core.stored.notify || platform.watching)
        platform.noticesAllowed = true
        tap("แจ้งเมื่อเงินเข้า")
        lacks("เครื่องนี้ปิดการแจ้งเตือนของอัสนีไว้")
        sees("ถ้าปัดแอปทิ้งจะไม่แจ้งจนกว่าจะเปิดใหม่")
        assertTrue(core.stored.notify && platform.watching)
        tap("แจ้งเมื่อเงินเข้า")
        assertFalse(core.stored.notify || platform.watching)
    }

    @Test
    fun nwcIsNotOffered() = phone(FakeCore()) {
        lacks("Nostr Wallet Connect")
        tap("ต่อไป")
        assertIs<Screen.Server>(app.top)
    }

    @Test
    fun openingTheAppTellsWhatCameIn() = phone(FakeCore(lnbitsBook()).apply { income = listOf(Income("เก็บเที่ยว", 1_500)) }) {
        sees("เงินเข้า 1,500 sats · เข้าเก็บเที่ยว")
        wait(3_000)
        app.refresh()
        ui.waitForIdle()
        lacks("เงินเข้า 1,500 sats")
    }

    @Test
    fun aNoticeSaysWhatCameInAndHidesItWhenAsked() {
        val core = FakeCore(lnbitsBook()).apply { income = listOf(Income("เก็บเที่ยว", 1_500)) }
        fun told() = incomeNotice(core)?.let { it.title to it.text }
        assertEquals(null, told())
        assertTrue("lookForIncome" !in core.calls, "off means the network is left alone")
        core.stored = core.stored.copy(notify = true)
        assertEquals("เงินเข้า 1,500 sats" to "เข้าเก็บเที่ยว", told())
        core.income += Income(null, 500)
        core.stored = core.stored.copy(language = Language.ENGLISH)
        assertEquals("Received 2,000 sats" to "2 payments", told())
        core.stored = core.stored.copy(hideOnOpen = true)
        assertEquals("Money received" to "2 payments", told())
        core.income = emptyList()
        assertEquals(null, told())
    }
}
