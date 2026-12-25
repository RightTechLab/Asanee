package com.asanee.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.asanee.ffi.Pocket
import kotlinx.coroutines.delay

@Composable
fun PocketScreen(app: AppState, screen: Screen.Pocket) {
    val pocket = app.pocket(screen.id)
    LaunchedEffect(screen.id, app.snapshot) { app.loadPocketTxs() }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Hero(app, pocket)
        ScrollBody(Modifier.widthIn(max = PageWidth).weight(1f), PaddingValues(16.dp, 16.dp, 16.dp, bottomSpace(24.dp)), 12) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AppButton(t("รับ", "Receive"), Modifier.weight(1f), glyph = Glyph.Down, height = 52, size = 16, glyphSize = 20) { app.openReceive(pocket.id) }
                AppButton(t("จ่าย", "Pay"), Modifier.weight(1f), ButtonKind.Outline, glyph = Glyph.Up, height = 52, size = 16, glyphSize = 20) { app.openScan(pocket.id) }
                AppButton(t("ย้าย", "Move"), Modifier.weight(1f), ButtonKind.Outline, glyph = Glyph.Swap, height = 52, size = 16, glyphSize = 20) { app.openMove(from = pocket.id) }
            }
            val address = pocket.address
            if (address != null) CopyRow(app, "Lightning address", address, 64)
            else if (app.hasAddresses) NoAddress { app.openEdit(pocket.id) }
            Text(t("รายการ", "Activity"), Modifier.padding(start = 4.dp, top = 6.dp).semantics { heading() }, style = type(16, Bold))
            val txs = screen.txs
            if (txs != null && txs.isEmpty()) Card(Modifier) {
                Column(Modifier.fillMaxWidth().padding(24.dp, 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(t("ยังไม่มีรายการ", "Nothing here yet"), style = type(16, Bold))
                    Text(t("ย้ายเงินมาใส่ หรือรับเงินครั้งแรกได้เลย", "Move some money in, or receive your first payment"), color = Palette.Dim, style = type(15), textAlign = TextAlign.Center)
                }
            } else if (txs != null) Card {
                txs.forEachIndexed { i, tx ->
                    if (i > 0) Line()
                    TxRow(app, tx, pocket.id)
                }
            }
        }
    }
}

@Composable
private fun Hero(app: AppState, pocket: Pocket) {
    val money = app.money
    val ink = Palette.Ink
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(bottomStart = 34.dp, bottomEnd = 34.dp)).background(pocket.fill), Alignment.TopCenter) {
        HeroBubbles(pocket.fill, Modifier.matchParentSize())
        Column(Modifier.topSafe().widthIn(max = PageWidth).padding(16.dp, 0.dp, 16.dp, 22.dp)) {
            Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(Glyph.Prev, t("กลับ", "Back"), ink, 26, modifier = Modifier.offset((-8).dp), onClick = app::back)
                Text(pocket.name, Modifier.weight(1f).semantics { heading() }, ink, style = type(20, Bold))
                HideButton(app, ink)
                IconButton(Glyph.Pen, t("แก้กระเป๋า", "Edit pocket"), ink, modifier = Modifier.offset(8.dp)) { app.openEdit(pocket.id) }
            }
            Row(Modifier.padding(top = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f).tap(rounded(16), money.hasBaht, t("สลับหน่วยเงิน", "Switch currency"), onClick = app::swapUnit)) {
                    Fit(money.balanceNumber(pocket.balance), type(44, Bold, 1.15f), Modifier.fillMaxWidth(), ink)
                    Fit(listOfNotNull(money.unit, money.balanceOther(pocket.balance)).joinToString(" · "), type(16, Medium), Modifier.fillMaxWidth(), ink)
                }
                GoalRing(pocket, 92, 7f, 40)
            }
            if (pocket.goal > 0) Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
                Text(t("${pocket.percent}% ของเป้า ${money.balance(pocket.goal)}", "${pocket.percent}% of ${money.balance(pocket.goal)}"), Modifier.weight(1f), ink, style = type(15, Bold))
                Text(if (pocket.balance >= pocket.goal) t("ถึงเป้าแล้ว", "Goal reached") else t("อีก ${money.balance(pocket.goal - pocket.balance)}", "${money.balance(pocket.goal - pocket.balance)} to go"), color = ink, style = type(15, Bold))
            }
        }
    }
}

/** True for two seconds after the returned function runs. */
@Composable
fun rememberCopied(): Pair<Boolean, () -> Unit> {
    var times by remember { mutableIntStateOf(0) }
    LaunchedEffect(times) { if (times > 0) { delay(2000); times = 0 } }
    return (times > 0) to { times++ }
}

@Composable
fun CopyRow(app: AppState, label: String?, text: String, height: Int) {
    val (copied, onCopied) = rememberCopied()
    Row(
        Modifier.fillMaxWidth().tap(rounded(20)) { app.platform.copy(text); onCopied() }.background(Palette.Card)
            .heightIn(min = height.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            if (label != null) Text(label, color = Palette.Dim, style = type(13, line = 1.4f))
            Text(text, style = if (label != null) type(16, Medium) else type(17, Bold))
        }
        Text(if (copied) t("คัดลอกแล้ว", "Copied") else t("คัดลอก", "Copy"), Modifier.announced(), style = type(15, Bold))
    }
}

@Composable
private fun NoAddress(onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().dashed(Palette.Edge, 20).tap(rounded(20), onClick = onClick).heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(t("ยังไม่มี Lightning address", "No Lightning address yet"), style = type(16, Bold))
            Text(t("ตั้งชื่อไว้ให้คนอื่นโอนเข้ากระเป๋านี้", "Set a name so people can send to this pocket"), color = Palette.Dim, style = type(14, line = 1.4f))
        }
        Text(t("ตั้งชื่อ", "Set name"), style = type(15, Bold))
    }
}
