package com.asanee.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun PickSheet(app: AppState, use: PickFor) {
    val money = app.money
    val top = app.top
    val title = when (use) {
        PickFor.MoveFrom -> t("ย้ายจากกระเป๋าไหน", "Move from which pocket?")
        PickFor.MoveTo -> t("ย้ายไปกระเป๋าไหน", "Move to which pocket?")
        PickFor.PayFrom -> t("จ่ายจากกระเป๋าไหน", "Pay from which pocket?")
        PickFor.ReceiveInto -> t("รับเข้ากระเป๋าไหน", "Receive into which pocket?")
    }
    val chosen = when (use) {
        PickFor.MoveFrom -> (top as? Screen.Move)?.from
        PickFor.MoveTo -> (top as? Screen.Move)?.to
        PickFor.PayFrom -> (top as? Screen.Confirm)?.payFrom
        PickFor.ReceiveInto -> (top as? Screen.Receive)?.pocket
    }
    val other = (top as? Screen.Move)?.let { if (use == PickFor.MoveTo) it.from else it.to }
    val needs = (top as? Screen.Confirm)?.let { it.amount + (it.quote?.maxFee ?: 0) } ?: Long.MIN_VALUE
    val pockets = app.snapshot?.pockets.orEmpty() + if (use == PickFor.ReceiveInto) emptyList() else listOf(app.pocket(LOOSE))
    BottomSheet(title, { app.sheet = null }) {
        Text(title, Modifier.padding(start = 4.dp, bottom = 8.dp), style = type(20, Bold))
        Column(Modifier.verticalScroll(rememberScrollState())) {
            pockets.filter { it.id != other }.forEach { pocket ->
                val on = pocket.id == chosen
                Row(
                    Modifier.fillMaxWidth().selectableTap(rounded(12), on) { app.pick(use, pocket.id) }.heightIn(min = 67.dp).padding(horizontal = 4.dp, vertical = 6.dp),
                    Arrangement.spacedBy(12.dp),
                    Alignment.CenterVertically,
                ) {
                    Tile(pocket.glyph, pocket.fill, 46.dp, 15, 25)
                    Column(Modifier.weight(1f)) {
                        Text(pocket.name, style = type(17, Bold, 1.4f))
                        if (pocket.balance < needs) Text(t("เงินไม่พอสำหรับรายการนี้", "Not enough for this payment"), color = Palette.Bad, style = type(13, line = 1.4f))
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(money.balance(pocket.balance), style = type(16, Bold, 1.4f))
                        money.balanceOther(pocket.balance)?.let { Text(it, color = Palette.Dim, style = type(13, line = 1.4f)) }
                    }
                    if (on) Icon(Glyph.Tick, 22, stroke = 2f)
                }
                Line()
            }
        }
    }
}
