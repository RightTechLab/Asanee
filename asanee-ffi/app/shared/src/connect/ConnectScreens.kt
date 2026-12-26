package com.asanee.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.asanee.ffi.Backend

@Composable
fun ImportScreen(app: AppState, screen: Screen.Import) {
    val money = app.money
    val chosen = screen.preview.others.filter { it.id !in screen.skipped }
    Page(t("เลือกกระเป๋าที่จะนำเข้า", "Choose pockets to import"), app::back, 12, footer = {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp).announced(), Arrangement.SpaceBetween) {
            Text(t("ยอดรวมในแอป", "Total in the app"), color = Palette.Dim)
            Text(money.full(screen.preview.main.balance + chosen.sumOf { it.balance }), style = type(16, Bold))
        }
        AppButton(t("นำเข้า ${chosen.size} กระเป๋า", "Import ${counted(chosen.size, "pocket")}"), onClick = app::finishImport)
    }) {
        Text(t("ใบที่ไม่เลือกยังอยู่ใน LNbits แต่จะไม่นับในยอดรวมของแอป", "Wallets you leave out stay in LNbits but don't count in the app's total"), Modifier.padding(horizontal = 4.dp), color = Palette.Dim)
        Card {
            ImportRow(Glyph.Tray, LOOSE_COLOR, t("กระเป๋าหลักของ LNbits", "Main LNbits wallet"), t("${money.full(screen.preview.main.balance)} · ใช้เป็นเงินที่ยังไม่จัด", "${money.full(screen.preview.main.balance)} · becomes Unsorted"))
            screen.preview.others.forEachIndexed { i, wallet ->
                val on = wallet.id !in screen.skipped
                Line()
                ImportRow(
                    POCKET_ICONS.values.elementAt(i % POCKET_ICONS.size).first, POCKET_COLORS[i % POCKET_COLORS.size].second,
                    wallet.name, money.full(wallet.balance),
                    Modifier.toggleable(on, role = Role.Checkbox) {
                        app.edit<Screen.Import> { it.copy(skipped = if (on) it.skipped + wallet.id else it.skipped - wallet.id) }
                    },
                ) {
                    Box(
                        Modifier.size(28.dp).background(if (on) Palette.Text else Color.Transparent, rounded(9))
                            .border(2.dp, if (on) Palette.Text else Palette.Edge, rounded(9)),
                        Alignment.Center,
                    ) { if (on) Icon(Glyph.Tick, 20, Palette.Page, 2f) }
                }
            }
        }
    }
}

@Composable
private fun ImportRow(glyph: Glyph, color: Color, name: String, text: String, modifier: Modifier = Modifier, end: @Composable () -> Unit = {}) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = 6.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Tile(glyph, color, 44.dp, 14, 24)
        Column(Modifier.weight(1f)) {
            Text(name, style = type(16, Bold, 1.4f))
            Text(text, color = Palette.Dim, style = type(13, line = 1.4f))
        }
        end()
    }
}

@Composable
fun NwcScreen(app: AppState, screen: Screen.Nwc) {
    Page(t("เชื่อมด้วย NWC", "Connect with NWC"), app::back, 18, footer = {
        AppButton(t("เชื่อมต่อ", "Connect"), enabled = screen.link.isNotBlank()) { app.connectNwc(screen.link) }
    }) {
        if (screen.renews != null) Banner(Glyph.Clock, t("การเชื่อมต่อหมดอายุ สแกนหรือวางลิงก์อีกครั้งเพื่อใช้งานต่อ", "Your connection expired. Scan or paste a link again to continue."), Palette.Warn)
        ScanFrame(app.platform, t("ส่องกล้องไปที่ QR ของ NWC", "Point the camera at the NWC QR"), Modifier.fillMaxWidth().height(300.dp)) {
            // The link that just failed is still in front of the camera when this screen comes back.
            if (it != screen.link) app.connectNwc(it)
        }
        Labelled(t("หรือวางลิงก์", "Or paste a link"), { Note(Glyph.Warn, t("ลิงก์นี้ใช้จ่ายเงินได้ อย่าส่งให้ใคร", "This link can spend your money. Don't send it to anyone."), Palette.Warn) }) {
            fun set(link: String) = app.edit<Screen.Nwc> { it.copy(link = link) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Field(t("ลิงก์ NWC", "NWC link"), screen.link, ::set, Modifier.weight(1f), placeholder = "nostr+walletconnect://…", keyboard = plainKeyboard(KeyboardType.Password))
                AppButton(t("วาง", "Paste"), Modifier.width(84.dp), ButtonKind.Outline, radius = 16) { app.platform.paste()?.let(::set) }
            }
        }
    }
}

@Composable
fun ConnectingScreen(app: AppState, screen: Screen.Connecting) {
    val name = if (screen.service == Backend.LNBITS) "LNbits" else "NWC"
    Outcome(t("กำลังเชื่อมต่อ", "Connecting"), t("กำลังคุยกับ $name ของคุณ ปกติไม่เกิน 10 วินาที", "Talking to your $name. This usually takes under 10 seconds."), { Spinner(app.platform.reduceMotion) }, footer = {
        AppButton(t("ยกเลิก", "Cancel"), kind = ButtonKind.Outline, onClick = app::back)
    })
}

@Composable
fun ConnectedScreen(app: AppState) {
    val snapshot = app.snapshot ?: return
    val money = app.money
    val count = snapshot.pockets.size
    val text = when {
        count == 0 -> t("สร้างกระเป๋าแรกได้ที่หน้าหลัก", "Create your first pocket on the home screen")
        snapshot.account.backend == Backend.LNBITS -> t("นำเข้า $count กระเป๋าแล้ว", "${counted(count, "pocket")} imported")
        else -> t("เจอ $count กระเป๋าที่เคยจัดไว้", "Found ${counted(count, "pocket")} you set up before")
    }
    Outcome(t("เชื่อมต่อแล้ว", "Connected"), text, { Mark(Glyph.Okay, Palette.Good) }, footer = { AppButton(t("ดูกระเป๋าของฉัน", "See my pockets"), onClick = app::home) }) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            BigAmount(money.balanceNumber(snapshot.total), money.unit, 40, 1.2f)
            money.balanceOther(snapshot.total)?.let { Text(it, color = Palette.Dim) }
        }
    }
}

@Composable
fun ConnectFailedScreen(app: AppState, screen: Screen.ConnectFailed) {
    Outcome(screen.title, screen.body, { Mark(Glyph.Nonet, Palette.Bad) }, urgent = true, footer = { AppButton(t("ลองอีกครั้ง", "Try again"), onClick = app::back) }) {
        if (screen.tips.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { screen.tips.forEach { Text("•  $it") } }
    }
}

@Composable
fun LockedScreen(app: AppState) {
    Outcome(
        t("อัสนีล็อกอยู่", "Asanee is locked"),
        if (app.noDeviceLock) t("เครื่องนี้ยังไม่ได้ตั้งรหัส ลายนิ้วมือ หรือ Face ID เลยยืนยันไม่ได้ว่าเป็นคุณ", "This phone has no passcode, fingerprint or Face ID, so it can't tell that it's you") else t("ใช้ Face ID หรือลายนิ้วมือเพื่อเปิด", "Use Face ID or your fingerprint to open"),
        { FingerButton(t("ปลดล็อกด้วยใบหน้าหรือลายนิ้วมือ", "Unlock with your face or fingerprint"), 112, 60, app::unlock) },
        top = { Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 40.dp)) { Logo(96) } },
        footer = { if (app.noDeviceLock) AppButton(t("ปิดล็อกแอป แล้วเปิดอัสนี", "Turn off the lock and open Asanee"), kind = ButtonKind.Outline, onClick = app::openWithoutLock) },
    )
}
