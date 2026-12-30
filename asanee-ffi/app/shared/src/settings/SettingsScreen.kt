package com.asanee.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.asanee.ffi.Backend
import com.asanee.ffi.Language
import com.asanee.ffi.Theme

private val Backend.title get() = if (this == Backend.LNBITS) "LNbits" else "NWC"

@Composable
fun SettingsScreen(app: AppState) {
    val account = app.account ?: return
    val prefs = app.prefs
    val money = app.money
    Page(t("ตั้งค่า", "Settings"), app::back, 20) {
        Section(t("การเชื่อมต่อ", "Connection")) {
            Card {
                Item {
                    Column(Modifier.weight(1f)) {
                        Text("${account.name} · ${account.backend.title}", style = type(16, Bold))
                        Text(account.host, color = Palette.Dim, style = type(14, line = 1.4f))
                    }
                    val well = !app.expired && !app.offline
                    val color = if (well) Palette.Good else Palette.Bad
                    Icon(if (well) Glyph.Okay else Glyph.Cross, 18, color, 2f)
                    Text(if (app.expired) t("หมดอายุ", "Expired") else if (app.offline) t("ออฟไลน์", "Offline") else t("เชื่อมต่ออยู่", "Connected"), color = color, style = type(14))
                }
                Line()
                Item(Modifier.tap(rounded(0)) { app.sheet = Sheet.Accounts }) {
                    Text(t("สลับบัญชี", "Switch account"), Modifier.weight(1f))
                    Icon(Glyph.Next, 20, Palette.Dim, 2f)
                }
                Line()
                Item(Modifier.tap(rounded(0)) { app.sheet = Sheet.Disconnect }) { Text(t("เลิกเชื่อมบัญชีนี้", "Disconnect this account"), color = Palette.Bad) }
            }
        }
        Section(t("แจ้งเตือน", "Notifications")) {
            Card { Switch(t("แจ้งเมื่อเงินเข้า", "When money comes in"), prefs.notify, app::setNotify) }
            if (app.noticesRefused) {
                Text(t("เครื่องนี้ปิดการแจ้งเตือนของอัสนีไว้ เปิดในตั้งค่าเครื่องก่อน", "This phone blocks notifications from Asanee. Allow them in its settings first."), color = Palette.Warn, style = type(14))
                AppButton(t("เปิดตั้งค่าเครื่อง", "Open settings"), kind = ButtonKind.Outline, height = 48, size = 15, onClick = app.platform::openAppSettings)
            } else {
                val limits = if (app.platform.closingStopsNotices) t(
                    "แจ้งทันทีได้แค่ราวครึ่งนาทีหลังออกจากแอป หลังจากนั้นอาจช้าเป็นชั่วโมง ถ้าปัดแอปทิ้งจะไม่แจ้งจนกว่าจะเปิดใหม่",
                    "Prompt only for about half a minute after you leave the app. After that it can take hours. If you swipe the app away, nothing comes until you open it again.",
                ) else t("มือถือเป็นคนเลือกเวลาเช็ก จึงอาจแจ้งช้ากว่าตอนเงินเข้าจริง", "Your phone decides when to check, so this can come later than the money.")
                Text(limits, color = Palette.Dim, style = type(14))
            }
        }
        Section(t("ความปลอดภัย", "Security")) {
            Card {
                Switch(t("ล็อกแอปเมื่อออก", "Lock when I leave the app"), prefs.lockOnOpen) { app.changePrefs(prefs.copy(lockOnOpen = it)) }
                Line()
                Switch(t("สแกนหน้าหรือนิ้วก่อนจ่าย", "Face or fingerprint before paying"), prefs.askBeforePay) { app.changePrefs(prefs.copy(askBeforePay = it)) }
                Line()
                Switch(t("ซ่อนยอดทุกครั้งที่เปิด", "Hide balances on opening"), prefs.hideOnOpen) { app.changePrefs(prefs.copy(hideOnOpen = it)) }
            }
        }
        if (money.hasBaht) Section(t("หน่วยเงินหลัก", "Main currency")) {
            Choice(listOf(false to "sats", true to t("บาท", "baht")), money.baht, app::setBahtFirst)
            Text(t("1 บาท ≈ ${grouped(money.satsPerBaht ?: 0)} sats เงินบาทเป็นค่าประมาณ", "1 baht ≈ ${grouped(money.satsPerBaht ?: 0)} sats. Baht amounts are estimates."), color = Palette.Dim, style = type(14))
        }
        Section(t("ภาษา", "Language")) {
            Choice(listOf(Language.SYSTEM to t("ตามเครื่อง", "Phone"), Language.THAI to "ไทย", Language.ENGLISH to "English"), prefs.language) {
                app.changePrefs(prefs.copy(language = it))
            }
        }
        Section(t("หน้าตา", "Appearance")) {
            Choice(listOf(Theme.SYSTEM to t("ตามเครื่อง", "Phone"), Theme.LIGHT to t("สว่าง", "Light"), Theme.DARK to t("มืด", "Dark")), prefs.theme) {
                app.changePrefs(prefs.copy(theme = it))
            }
        }
    }
}

@Composable
private fun <T> Choice(choices: List<Pair<T, String>>, chosen: T, onChoose: (T) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        choices.forEach { (value, name) -> Chip(name, value == chosen, Modifier.weight(1f)) { onChoose(value) } }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, Modifier.padding(start = 4.dp).semantics { heading() }, Palette.Dim, style = type(15, Bold))
        content()
    }
}

@Composable
private fun Item(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) = Row(
    modifier.fillMaxWidth().heightIn(min = 60.dp).padding(16.dp, 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically, content,
)

@Composable
private fun Switch(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Item(Modifier.toggleable(on, role = Role.Switch, onValueChange = onChange)) {
        Text(label, Modifier.weight(1f))
        Box(
            Modifier.size(52.dp, 32.dp).background(if (on) Palette.Text else Color.Transparent, rounded(16))
                .border(2.dp, if (on) Palette.Text else Palette.Edge, rounded(16)).padding(6.dp),
            if (on) Alignment.CenterEnd else Alignment.CenterStart,
        ) { Box(Modifier.size(20.dp).background(if (on) Palette.Page else Palette.Text, CircleShape)) }
    }
}

@Composable
fun AccountsSheet(app: AppState) {
    BottomSheet(t("สลับบัญชี", "Switch account"), { app.sheet = null }, 12) {
        Text(t("สลับบัญชี", "Switch account"), Modifier.padding(start = 4.dp), style = type(20, Bold))
        app.accounts.forEach { account ->
            val on = account.id == app.account?.id
            Row(
                Modifier.fillMaxWidth().selectableTap(rounded(20), on) { app.switchTo(account) }.border(1.dp, Palette.Edge, rounded(20))
                    .heightIn(min = 72.dp).padding(16.dp, 8.dp),
                Arrangement.spacedBy(12.dp),
                Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(account.name, style = type(17, Bold, 1.4f))
                    Text("${account.backend.title} · ${app.money.balance(account.total)}", color = Palette.Dim, style = type(14, line = 1.4f))
                }
                if (on) Icon(Glyph.Tick, 24)
            }
        }
        AppButton(t("เชื่อมบัญชีเพิ่ม", "Connect another account"), kind = ButtonKind.Outline, glyph = Glyph.Plus) { app.push(Screen.Start()) }
    }
}

@Composable
fun DisconnectSheet(app: AppState) {
    val account = app.account ?: return
    val lost = if (account.backend == Backend.NWC) t("แต่การแบ่งกระเป๋าในแอปนี้จะหายไป", "but the way you split it into pockets here will be lost.") else t("เชื่อมใหม่ได้ทุกเมื่อ", "and you can connect again any time.")
    // LNbits cancels a token only for the password, which the app does not keep.
    val token = if (account.backend == Backend.NWC) "" else t(
        "\n\nโทเคนของแอปยังใช้ได้ที่เซิร์ฟเวอร์ จนกว่าคุณจะเข้าสู่ระบบด้วยรหัสผ่านในเครื่องนี้อีกครั้ง ถ้าจะยกเลิกทันที ลบเองได้บนเว็บ LNbits ที่ Access Control List ชื่อ Asanee",
        "\n\nThis app's token still works on the server until you log in with your password on this phone again. To cancel it now, delete it on the LNbits website, under Access Control List, Asanee.",
    )
    ConfirmSheet(app, t("เลิกเชื่อม${account.name}?", "Disconnect ${account.name}?"), t("เงินยังอยู่ที่ ${account.host} เหมือนเดิม $lost", "Your money stays at ${account.host}, $lost") + token, t("เลิกเชื่อม", "Disconnect"), t("เชื่อมไว้ก่อน", "Stay connected"), t("กำลังเลิกเชื่อม…", "Disconnecting…"), Work.Disconnect, app::disconnect)
}

@Composable
fun DeleteSheet(app: AppState) {
    val id = (app.top as? Screen.Edit)?.id ?: return
    val pocket = app.pocket(id)
    val address = if (pocket.address != null) t(" ส่วน Lightning address จะรับเงินไม่ได้อีก", " Its Lightning address will stop receiving.") else ""
    ConfirmSheet(
        app, t("ลบกระเป๋า${pocket.name}?", "Delete ${pocket.name}?"), t("เงิน ${app.money.balance(pocket.balance)} จะย้ายไปที่ยังไม่จัดกระเป๋า$address", "Its ${app.money.balance(pocket.balance)} will move to Unsorted.$address"),
        t("ลบกระเป๋า", "Delete pocket"), t("เก็บไว้ก่อน", "Keep it"), t("กำลังลบ…", "Deleting…"), Work.DeletePocket, app::deletePocket,
    )
}

@Composable
private fun ConfirmSheet(app: AppState, title: String, text: String, yes: String, no: String, waiting: String, work: Work, onYes: () -> Unit) {
    BottomSheet(title, { app.sheet = null }, 16) {
        // Large text must not push the buttons off the screen.
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Text(title, style = type(21, Bold))
            Text(text, color = Palette.Dim)
        }
        WorkButton(app, yes, waiting, app.work == work, kind = ButtonKind.Danger, onClick = onYes)
        AppButton(no, kind = ButtonKind.Outline, enabled = app.work != work) { app.sheet = null }
    }
}
