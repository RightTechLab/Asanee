package com.asanee.app

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.asanee.ffi.PayOutcome
import com.asanee.ffi.Payee
import com.asanee.ffi.PayeeKind

@Composable
fun ScanScreen(app: AppState, screen: Screen.Scan) {
    Page(t("สแกนจ่าย", "Scan to pay"), app::back, 14, footer = {
        AppButton(t("วางหรือพิมพ์แทน", "Paste or type instead"), kind = ButtonKind.Outline) { app.switchPayInput() }
    }) {
        ScanFrame(app.platform, if (app.work == Work.ReadPayee) t("กำลังอ่าน QR…", "Reading QR…") else t("วาง QR ให้อยู่ในกรอบ", "Fit the QR inside the frame"), Modifier.fillMaxWidth().weight(1f).heightIn(min = 300.dp), app::readPayee)
        if (screen.problem != null) Banner(Glyph.Cross, screen.problem, Palette.Bad, urgent = true)
    }
}

@Composable
fun PasteScreen(app: AppState, screen: Screen.Paste) {
    Page(t("จ่ายเงิน", "Payment"), app::back, 14, frozen = app.work == Work.ReadPayee, footer = {
        WorkButton(app, t("ต่อไป", "Next"), t("กำลังอ่าน…", "Reading…"), app.work == Work.ReadPayee, screen.text.isNotBlank()) { app.readPayee(screen.text) }
    }) {
        Labelled(t("จ่ายให้ใคร", "Who are you paying?"), { FieldError(screen.problem) }) {
            Field(
                t("จ่ายให้ใคร", "Who are you paying?"), screen.text, { typed -> app.edit<Screen.Paste> { it.copy(text = typed, problem = null) } },
                placeholder = t("วาง invoice, LNURL หรือ Lightning address", "Paste an invoice, LNURL or Lightning address"), edge = if (screen.problem != null) Palette.Bad else Palette.Edge, lines = 4,
            )
        }
        AppButton(t("สแกน QR แทน", "Scan a QR instead"), kind = ButtonKind.Outline, glyph = Glyph.Scan) { app.switchPayInput() }
    }
}

@Composable
private fun PayeeCard(payee: Payee) {
    Card {
        Row(Modifier.padding(16.dp, 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Icon(if (payee.kind == PayeeKind.INVOICE) Glyph.Bill else Glyph.Person, 28)
            Column(Modifier.weight(1f)) {
                val kind = when (payee.kind) {
                    PayeeKind.INVOICE -> t("บิล Lightning", "Lightning bill")
                    PayeeKind.ADDRESS -> "Lightning address"
                    PayeeKind.LNURL -> "LNURL"
                }
                Text(if (payee.kind == PayeeKind.INVOICE) t("$kind · ข้อความจากคนออกบิล", "$kind · words from whoever made it") else t("จ่ายให้ · $kind", "Pay to · $kind"), color = Palette.Dim, style = type(13, line = 1.4f))
                Text(payee.name, style = type(17, Bold, 1.4f), maxLines = 3, overflow = TextOverflow.Ellipsis)
                payee.note?.takeIf { it.isNotBlank() }?.let { Text(it, color = Palette.Dim, style = type(14, line = 1.4f), maxLines = 3, overflow = TextOverflow.Ellipsis) }
            }
        }
    }
}

@Composable
fun PayAmountScreen(app: AppState, screen: Screen.PayAmount) {
    val money = app.money
    val payee = screen.payee
    val sats = screen.amount.sats(money)
    Page(t("จ่ายเท่าไหร่", "Pay how much?"), app::back, 14, footer = {
        AppButton(t("ต่อไป", "Next"), enabled = sats > 0 && sats in payee.min..payee.max, onClick = app::confirmAmount)
    }) {
        PayeeCard(payee)
        AmountEntry(screen.amount, money, app::swapUnit)
        if (sats > 0 && sats !in payee.min..payee.max)
            Banner(Glyph.Info, t("ปลายทางรับได้ ${grouped(payee.min)} ถึง ${grouped(payee.max)} sats", "They accept ${grouped(payee.min)} to ${grouped(payee.max)} sats"), Palette.Warn, urgent = true)
        Spacer(Modifier.weight(1f))
        Keypad { key -> app.edit<Screen.PayAmount> { it.copy(amount = it.amount.press(key)) } }
    }
}

@Composable
fun ConfirmScreen(app: AppState, screen: Screen.Confirm) {
    val money = app.money
    val pocket = app.pocket(screen.payFrom)
    val quote = screen.quote
    LaunchedEffect(screen.payFrom, app.snapshot) { app.loadQuote() }
    fun pick() { app.sheet = Sheet.Pick(PickFor.PayFrom) }
    Page(t("ตรวจก่อนจ่าย", "Check before paying"), app::back, 14, footer = {
        AppButton(t("ยืนยันจ่าย", "Confirm payment"), enabled = screen.payable && !app.paying, glyph = Glyph.Finger, glyphSize = 24, onClick = app::askToPay)
    }) {
        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            BigAmount(money.number(screen.amount), money.unit, 46, 1.2f)
            money.other(screen.amount)?.let { Text(it, color = Palette.Dim) }
        }
        PayeeCard(screen.payee)
        PocketBar(pocket, t("จ่ายจาก", "Pay from"), money.balance(pocket.balance), chevron = true, onClick = ::pick)
        if (quote != null) {
            Card {
                Column(Modifier.padding(16.dp, 6.dp)) {
                    val short = quote.shortBy > 0
                    Fact(t("ค่าธรรมเนียม", "Fee"), t("ไม่เกิน ${money.full(quote.maxFee)}", "Up to ${money.full(quote.maxFee)}"))
                    Fact(t("รวมไม่เกิน", "Total, at most"), money.full(quote.amount + quote.maxFee), strong = true, last = short)
                    if (!short) Fact(t("เหลือในกระเป๋า", "Left in pocket"), money.balance(quote.leftAfter), last = true)
                }
            }
            if (quote.shortBy > 0) Column(
                Modifier.fillMaxWidth().border(1.5.dp, Palette.Bad, rounded(20)).padding(16.dp, 14.dp),
                Arrangement.spacedBy(12.dp),
            ) {
                Row(Modifier.announced(urgent = true), Arrangement.spacedBy(10.dp)) {
                    Icon(Glyph.Cross, 24, Palette.Bad)
                    Text(t("เงินไม่พอ ขาดอีก ${money.full(quote.shortBy)}", "Not enough money. You need ${money.full(quote.shortBy)} more."), color = Palette.Bad, style = type(16, Bold))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AppButton(t("เปลี่ยนกระเป๋า", "Change pocket"), Modifier.weight(1f), ButtonKind.Outline, height = 48, size = 15, onClick = ::pick)
                    AppButton(t("ย้ายเงินมาเพิ่ม", "Move money in"), Modifier.weight(1f), ButtonKind.Outline, height = 48, size = 15, onClick = app::topUp)
                }
            }
            if (quote.twinChecking) Banner(Glyph.Warn, t("บิลนี้กำลังตรวจสอบอยู่ รอผลก่อน อย่าจ่ายซ้ำ", "This bill is still being checked. Wait for the result and don't pay again."), Palette.Warn, urgent = true)
        }
        if (screen.problem != null) Banner(Glyph.Cross, screen.problem, Palette.Bad, urgent = true)
    }
}

@Composable
fun PayingScreen(app: AppState, screen: Screen.Paying) {
    Outcome(t("กำลังจ่าย", "Paying"), screen.order.payee.name, { Spinner(app.platform.reduceMotion) })
}

@Composable
fun PayResultScreen(app: AppState, screen: Screen.PayResult) {
    val money = app.money
    val from = app.pocket(screen.pocket)
    when (val outcome = screen.outcome) {
        is PayOutcome.Paid -> Outcome(if (screen.move) t("ย้ายสำเร็จ", "Moved") else t("จ่ายสำเร็จ", "Paid"), null, { Mark(Glyph.Okay, Palette.Good) }, footer = { AppButton(t("เสร็จแล้ว", "Done"), onClick = app::home) }, under = {
            Fit(money.full(screen.amount), type(40, Bold, 1.25f), Modifier.fillMaxWidth().padding(top = 6.dp), align = TextAlign.Center)
            money.other(screen.amount)?.let { Text(it, color = Palette.Dim) }
        }) {
            Card {
                Column(Modifier.padding(16.dp, 6.dp)) {
                    Fact(t("ถึง", "To"), screen.payee)
                    Fact(t("จาก", "From"), from.name)
                    Fact(t("ค่าธรรมเนียม", "Fee"), money.full(screen.fee), last = true)
                }
            }
        }
        is PayOutcome.Failed -> Outcome(if (screen.move) t("ย้ายไม่สำเร็จ", "Move failed") else t("จ่ายไม่สำเร็จ", "Payment failed"), failure(outcome.reason, screen), { Mark(Glyph.Cross, Palette.Bad) }, urgent = true, footer = {
            if (screen.order != null) AppButton(t("ลองจ่ายอีกครั้ง", "Try paying again"), onClick = app::retryPayment)
            AppButton(t("กลับหน้าหลัก", "Back to home"), kind = if (screen.order != null) ButtonKind.Outline else ButtonKind.Main, onClick = app::home)
        }) {
            Card {
                Column(Modifier.padding(16.dp)) {
                    Text(t("เงินยังอยู่ครบ", "Your money is all there"), style = type(16, Bold))
                    Text(t("${from.name}มี ${money.balance(from.balance)} เท่าเดิม ${if (screen.move) "ย้าย" else "จ่าย"}ใหม่ได้เลย", "${from.name} still has ${money.balance(from.balance)}. You can ${if (screen.move) "move it" else "pay"} again."), color = Palette.Dim)
                }
            }
        }
        PayOutcome.Checking -> Outcome(t("กำลังตรวจสอบ", "Checking"), t("ส่ง ${money.full(screen.amount)} ไป ${screen.payee} แล้ว แต่ยังไม่รู้ผล บางรายการใช้เวลาหลายชั่วโมง", "${money.full(screen.amount)} was sent to ${screen.payee}, but there's no result yet. Some payments take hours."), { Mark(Glyph.Clock, Palette.Warn) }, footer = {
            AppButton(t("กลับหน้าหลัก", "Back to home"), onClick = app::home)
            if (screen.txId != null) WorkButton(app, t("เช็กผลอีกครั้ง", "Check again"), t("กำลังเช็ก…", "Checking…"), app.work == Work.Recheck, kind = ButtonKind.Outline, onClick = app::recheck)
        }) {
            Row(Modifier.fillMaxWidth().border(1.5.dp, Palette.Warn, rounded(22)).padding(16.dp).announced(urgent = true), Arrangement.spacedBy(12.dp)) {
                Icon(Glyph.Warn, 26, Palette.Warn)
                Column(Modifier.weight(1f)) {
                    val verb = if (screen.move) t("ย้าย", "move") else t("จ่าย", "pay")
                    val fee = if (screen.fee > 0) t(" (รวมค่าธรรมเนียมไม่เกิน ${money.full(screen.fee)})", " (including up to ${money.full(screen.fee)} in fees)") else ""
                    Text(t("อย่าเพิ่ง${verb}ซ้ำ", "Don't $verb again yet"), color = Palette.Warn, style = type(16, Bold))
                    Text(t("ถ้า${verb}อีกครั้ง เงินอาจออกสองรอบ เรากันไว้ ${money.full(screen.amount + screen.fee)}$fee ถ้าไม่สำเร็จเงินจะกลับเข้า${from.name}เอง", "If you $verb again, the money may leave twice. We've set aside ${money.full(screen.amount + screen.fee)}$fee. If it fails, the money goes back to ${from.name} by itself."))
                }
            }
        }
    }
}

/** The one cause worth naming is a missing route. Any other reason is passed on as the service gave it. */
private fun failure(reason: String, screen: Screen.PayResult): String {
    val what = if (screen.move) t("ย้ายไป${screen.payee}ไม่ได้ในตอนนี้", "Can't move to ${screen.payee} right now") else t("จ่ายให้ ${screen.payee} ไม่ได้ในตอนนี้", "Can't pay ${screen.payee} right now")
    return when {
        "route" in reason.lowercase() -> t("หาเส้นทางไปถึง ${screen.payee} ไม่ได้ในตอนนี้", "Can't find a route to ${screen.payee} right now")
        reason.isBlank() -> what
        else -> "$what\n$reason"
    }
}

@Composable
fun AuthSheet(app: AppState) {
    val order = app.top as? Screen.Confirm ?: return
    BottomSheet(t("ยืนยันว่าเป็นคุณ", "Confirm it's you"), { app.sheet = null }, 16, Alignment.CenterHorizontally) {
        FingerButton(t("ยืนยันด้วยใบหน้าหรือลายนิ้วมือ", "Confirm with your face or fingerprint"), 104, 56, app::authorize)
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(t("ยืนยันว่าเป็นคุณ", "Confirm it's you"), style = type(21, Bold))
            Text(
                "${order.question(app.money)}\n" +
                    if (app.noDeviceLock) t("เครื่องนี้ยังไม่ได้ตั้งรหัส ลายนิ้วมือ หรือ Face ID เลยยืนยันไม่ได้ว่าเป็นคุณ", "This phone has no passcode, fingerprint or Face ID, so it can't tell that it's you") else t("ใช้ Face ID หรือลายนิ้วมือของเครื่อง", "Use this phone's Face ID or fingerprint"),
                color = Palette.Dim, textAlign = TextAlign.Center,
            )
        }
        if (app.noDeviceLock) AppButton(t("เลิกถามก่อนจ่าย", "Stop asking before paying"), kind = ButtonKind.Outline, onClick = app::payWithoutAsking)
        AppButton(t("ยกเลิก", "Cancel"), kind = ButtonKind.Outline) { app.sheet = null }
    }
}
