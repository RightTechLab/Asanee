package com.asanee.app

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.asanee.ffi.TxKind

@Composable
fun HistoryScreen(app: AppState, screen: Screen.History) {
    LaunchedEffect(screen.year, screen.month, screen.pocket, screen.kind, app.snapshot) { app.loadHistory() }
    val now = app.now()
    Page(t("ประวัติ", "History"), app::back, 12, side = 0) {
        MonthCard(app, screen)
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 2.dp), Arrangement.spacedBy(8.dp)) {
            fun filter(id: String?) = app.edit<Screen.History> { it.copy(pocket = id) }
            Chip(t("ทุกกระเป๋า", "All pockets"), screen.pocket == null, icon = { Tile(Glyph.All, Palette.Text, 32.dp, 11, 20, 2f) }) { filter(null) }
            (app.snapshot?.pockets.orEmpty() + app.pocket(LOOSE)).forEach { p ->
                Chip(p.name, screen.pocket == p.id, icon = { Tile(p.glyph, p.fill, 32.dp, 11, 20, 2f) }) { filter(p.id) }
            }
        }
        Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
            listOf(null to t("ทั้งหมด", "All"), TxKind.IN to t("เข้า", "In"), TxKind.OUT to t("ออก", "Out"), TxKind.MOVE to t("ย้าย", "Move")).forEach { (kind, name) ->
                Chip(name, screen.kind == kind, Modifier.weight(1f)) { app.edit<Screen.History> { it.copy(kind = kind) } }
            }
        }
        val txs = screen.result?.txs ?: return@Page
        txs.groupBy { BangkokTime(it.at).epochDay }.values.forEach { day ->
            Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(6.dp)) {
                Text(
                    BangkokTime(day.first().at).dayLabel(now), Modifier.padding(start = 4.dp).semantics { heading() },
                    Palette.Dim, style = type(14, Bold),
                )
                Card {
                    day.forEachIndexed { i, tx ->
                        if (i > 0) Line()
                        TxRow(app, tx, screen.pocket)
                    }
                }
            }
        }
        if (txs.isEmpty()) Card(Modifier.padding(horizontal = 16.dp)) {
            Column(Modifier.fillMaxWidth().padding(24.dp, 28.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(t("ไม่มีรายการแบบที่เลือก", "Nothing matches"), style = type(16, Bold))
                    Text(t("ลองเปลี่ยนเดือนหรือตัวกรอง", "Try another month or filter"), color = Palette.Dim, style = type(15))
                }
                AppButton(t("ล้างตัวกรอง", "Clear filters"), kind = ButtonKind.Outline) { app.edit<Screen.History> { it.copy(pocket = null, kind = null) } }
            }
        }
    }
}

@Composable
private fun MonthCard(app: AppState, screen: Screen.History) {
    val result = screen.result
    val older = result?.hasOlder == true
    val newer = result?.hasNewer == true
    fun ink(on: Boolean) = if (on) Palette.Text else Palette.Edge
    Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().background(Palette.Card, rounded(24)).padding(16.dp, 6.dp, 16.dp, 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(Glyph.Prev, t("เดือนก่อน", "Previous month"), ink(older), 22, older, Modifier.offset((-12).dp)) { app.stepMonth(-1) }
            Text(monthTitle(screen.year, screen.month), Modifier.weight(1f).announced().semantics { heading() }, textAlign = TextAlign.Center, style = type(17, Bold))
            IconButton(Glyph.Next, t("เดือนถัดไป", "Next month"), ink(newer), 22, newer, Modifier.offset(12.dp)) { app.stepMonth(1) }
        }
        val moneyIn = result?.moneyIn ?: 0
        val moneyOut = result?.moneyOut ?: 0
        val top = maxOf(moneyIn, moneyOut, 1).toFloat()
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Sum(app.money, t("เข้า", "In"), moneyIn, moneyIn / top, Palette.Glow)
            Sum(app.money, t("ออก", "Out"), moneyOut, moneyOut / top, Palette.Dim)
        }
    }
}

@Composable
private fun Sum(money: Money, label: String, sats: Long, share: Float, color: Color) {
    Column {
        Row {
            Text(label, Modifier.weight(1f), Palette.Dim)
            Text(money.balance(sats), style = type(16, Bold))
        }
        Box(Modifier.fillMaxWidth().height(10.dp).background(Palette.Off, rounded(5))) {
            if (share > 0) Box(Modifier.fillMaxWidth(share).height(10.dp).background(color, rounded(5)))
        }
    }
}
