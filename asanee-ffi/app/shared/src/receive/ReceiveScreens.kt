package com.asanee.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay

@Composable
fun ReceiveScreen(app: AppState, screen: Screen.Receive) {
    val pocket = app.pocket(screen.pocket)
    val money = app.money
    LaunchedEffect(screen.pocket, pocket.address) { if (pocket.address != null) app.loadAddressQr(screen.pocket) }
    val footer: @Composable () -> Unit = {
        WorkButton(app, t("สร้าง QR", "Create QR"), t("กำลังสร้าง QR…", "Creating the QR…"), app.work == Work.MakeInvoice, screen.amount.sats(money) > 0, onClick = app::makeInvoice)
    }
    Page(t("รับเงิน", "Receive"), app::back, 14, frozen = app.work == Work.MakeInvoice, footer = if (screen.byAmount) ({ footer() }) else null) {
        PocketBar(pocket, t("เข้ากระเป๋า", "Into pocket"), null, chevron = true) { app.sheet = Sheet.Pick(PickFor.ReceiveInto) }
        fun byAmount(on: Boolean) = app.edit<Screen.Receive> { it.copy(byAmount = on) }
        if (app.hasAddresses) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(t("ให้ใครก็โอนได้", "Any amount"), !screen.byAmount, Modifier.weight(1f)) { byAmount(false) }
            Chip(t("กำหนดจำนวน", "Set amount"), screen.byAmount, Modifier.weight(1f)) { byAmount(true) }
        }
        val address = pocket.address
        when {
            screen.byAmount -> {
                AmountEntry(screen.amount, money, app::swapUnit)
                Spacer(Modifier.weight(1f))
                Keypad { key -> app.edit<Screen.Receive> { it.copy(amount = it.amount.press(key)) } }
            }
            address != null -> {
                Column(Modifier.fillMaxWidth().heightIn(min = 300.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    screen.addressQr?.let { QrCode(it, t("QR สำหรับรับเงินเข้า${pocket.name}", "QR to receive into ${pocket.name}"), 300) }
                }
                CopyRow(app, null, address, 60)
                Text(t("ให้คนโอนสแกนหรือพิมพ์ชื่อนี้ ใช้ซ้ำได้ตลอด", "People can scan this or type the name. It works every time."), Modifier.fillMaxWidth(), Palette.Dim, style = type(15), textAlign = TextAlign.Center)
            }
            else -> Column(
                Modifier.fillMaxWidth().dashed(Palette.Edge, 28).padding(24.dp, 32.dp),
                Arrangement.spacedBy(16.dp),
                Alignment.CenterHorizontally,
            ) {
                Icon(Glyph.Tag, 40)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(t("กระเป๋านี้ยังไม่มี Lightning address", "This pocket has no Lightning address yet"), style = type(19, Bold), textAlign = TextAlign.Center)
                    Text(t("ตั้งชื่อครั้งเดียว ใช้รับเงินได้ตลอด", "Set a name once and receive with it for good"), color = Palette.Dim, textAlign = TextAlign.Center)
                }
                AppButton(t("ตั้งชื่อ", "Set name"), kind = ButtonKind.Light) { app.openEdit(pocket.id) }
                AppButton(t("รับแบบกำหนดจำนวน", "Receive a set amount"), kind = ButtonKind.Outline) { byAmount(true) }
            }
        }
    }
}

@Composable
fun InvoiceScreen(app: AppState, screen: Screen.Invoice) {
    val money = app.money
    val invoice = screen.invoice
    var expired by remember { mutableStateOf(app.now() >= invoice.expiresAt) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(invoice) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // Looks once more after the time is up: the payment may have landed in the last seconds.
            while (!app.invoiceArrived(screen)) {
                if (app.now() >= invoice.expiresAt) { expired = true; break }
                delay(3000)
            }
        }
    }
    val (copied, onCopied) = rememberCopied()
    Page(t("รับเงินเข้า${app.pocket(screen.pocket).name}", "Receive into ${app.pocket(screen.pocket).name}"), app::back, 14) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Fit(money.full(invoice.amount), type(34, Bold, 1.25f), Modifier.fillMaxWidth(), align = TextAlign.Center)
            money.other(invoice.amount)?.let { Text(it, color = Palette.Dim) }
        }
        if (expired) {
            Banner(Glyph.Cross, t("QR นี้หมดเวลาแล้ว อย่าให้ใครโอนมา", "This QR has expired. Don't let anyone pay it."), Palette.Bad, urgent = true)
            AppButton(t("สร้าง QR ใหม่", "Create a new QR"), onClick = app::back)
            return@Page
        }
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            // Capitals fit a QR's compact mode, so the squares come out larger.
            QrCode("lightning:${invoice.bolt11.uppercase()}", t("QR สำหรับรับเงินเข้า${app.pocket(screen.pocket).name}", "QR to receive into ${app.pocket(screen.pocket).name}"), 320)
        }
        Row(
            Modifier.fillMaxWidth().background(Palette.Card, rounded(18)).heightIn(min = 48.dp).padding(14.dp, 8.dp).announced(),
            Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            Alignment.CenterVertically,
        ) {
            Icon(Glyph.Clock, 22, stroke = 2f)
            Text(t("รอเงินเข้า · ใช้ได้ถึง ${timeLabel(invoice.expiresAt, app.now())}", "Waiting · valid until ${timeLabel(invoice.expiresAt, app.now())}"), style = type(15, Medium))
        }
        AppButton(if (copied) t("คัดลอกแล้ว", "Copied") else t("คัดลอกบิล", "Copy bill"), kind = ButtonKind.Outline, glyph = Glyph.Copy) {
            app.platform.copy(invoice.bolt11, invoice.expiresAt)
            onCopied()
        }
    }
}

@Composable
fun ReceivedScreen(app: AppState, screen: Screen.Received) {
    val money = app.money
    val pocket = app.pocket(screen.pocket)
    Outcome(t("เงินเข้าแล้ว", "Money received"), null, { Mark(Glyph.Okay, Palette.Good) }, footer = { AppButton(t("เสร็จแล้ว", "Done"), onClick = app::home) }, under = {
        Fit("+${money.full(screen.amount)}", type(40, Bold, 1.25f), Modifier.fillMaxWidth().padding(top = 6.dp), align = TextAlign.Center)
        money.other(screen.amount)?.let { Text(it, color = Palette.Dim) }
    }) { PocketBar(pocket, null, money.balance(pocket.balance)) }
}
