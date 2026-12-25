package com.asanee.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
fun MoveScreen(app: AppState, screen: Screen.Move) {
    val money = app.money
    val from = app.pocket(screen.from)
    val sats = screen.amount.sats(money)
    val short = sats > from.balance
    fun set(amount: Amount) = app.edit<Screen.Move> { it.copy(amount = amount) }
    Page(t("ย้ายเงิน", "Move money"), app::back, 12, frozen = app.work == Work.Move, footer = {
        WorkButton(app, t("ย้ายเงิน", "Move money"), t("กำลังย้ายเงิน…", "Moving…"), app.work == Work.Move, screen.to != null && sats > 0 && !short, onClick = app::move)
    }) {
        Box(contentAlignment = Alignment.Center) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PocketBar(from, t("จาก", "From"), money.balance(from.balance)) { app.sheet = Sheet.Pick(PickFor.MoveFrom) }
                if (screen.to == null) ChooseTarget { app.sheet = Sheet.Pick(PickFor.MoveTo) }
                else app.pocket(screen.to).let { PocketBar(it, t("ไป", "To"), money.balance(it.balance)) { app.sheet = Sheet.Pick(PickFor.MoveTo) } }
            }
            Box(
                Modifier.size(48.dp).tap(CircleShape) {
                    app.edit<Screen.Move> { if (it.to == null) it else it.copy(from = it.to, to = it.from, amount = it.amount.copy(exact = null)) }
                }.background(Palette.Text).border(4.dp, Palette.Page, CircleShape).semantics { contentDescription = t("สลับต้นทางกับปลายทาง", "Swap from and to") },
                Alignment.Center,
            ) { Icon(Glyph.Swap, 22, Palette.Page, 2f) }
        }
        AmountEntry(screen.amount, money, app::swapUnit)
        if (short) Banner(Glyph.Cross, t("เงินไม่พอ ${from.name}มี ${money.balance(from.balance)}", "Not enough. ${from.name} has ${money.balance(from.balance)}."), Palette.Bad, urgent = true)
        Spacer(Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val all = from.balance.coerceAtLeast(0)
            AppButton(t("ครึ่งหนึ่ง", "Half"), Modifier.weight(1f), ButtonKind.Outline, height = 48, size = 15) { set(Amount.of(all / 2, money)) }
            AppButton(t("ทั้งหมด", "All"), Modifier.weight(1f), ButtonKind.Outline, height = 48, size = 15) { set(Amount.of(all, money)) }
        }
        Keypad { key -> app.edit<Screen.Move> { it.copy(amount = it.amount.press(key)) } }
    }
}

@Composable
private fun ChooseTarget(onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().dashed(Palette.Dim, 22).tap(rounded(22), onClick = onClick).heightIn(min = 66.dp).padding(horizontal = 16.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Icon(Glyph.Plus, 26)
        Text(t("เลือกกระเป๋าปลายทาง", "Choose a pocket to move to"), Modifier.weight(1f), style = type(17, Bold))
        Icon(Glyph.Next, 18, stroke = 2f)
    }
}
