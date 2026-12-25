package com.asanee.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.asanee.ffi.Pocket
import com.asanee.ffi.Tx
import com.asanee.ffi.TxKind
import com.asanee.ffi.TxState
import kotlin.math.roundToInt

internal val LOOSE_COLOR = Color(0xFFD3ACA6)

/** The loose money's own colour stands in for an index the design has no colour for. */
val Pocket.fill get() = POCKET_COLORS.getOrNull(color.toInt())?.second ?: LOOSE_COLOR
val Pocket.glyph get() = if (icon == "tray") Glyph.Tray else POCKET_ICONS[icon]?.first ?: Glyph.Bag
val Pocket.percent get() = (balance.toDouble() / goal * 100).roundToInt().coerceIn(0, 100)

private class Blob(val x: Float, val y: Float, val r: Float, val share: Float)

private const val LIGHT = 0.62f
private const val PALE = 0.35f
private val TILE = listOf(Blob(150f, 22f, 74f, LIGHT), Blob(142f, 34f, 42f, PALE), Blob(24f, 60f, 8f, LIGHT), Blob(58f, 46f, 4f, PALE))
private val HERO = listOf(Blob(336f, 120f, 150f, LIGHT), Blob(318f, 136f, 84f, PALE), Blob(40f, 290f, 18f, LIGHT), Blob(74f, 306f, 7f, PALE))

/** The pale circles on a tile, drawn on 174 by 138 and stretched over it. */
@Composable
private fun TileBubbles(color: Color, modifier: Modifier) = Canvas(modifier) {
    clipRect { scale(size.width / 174f, size.height / 138f, Offset.Zero) { TILE.forEach { drawCircle(color.tint(it.share), it.r, Offset(it.x, it.y)) } } }
}

/** The same circles behind the top of a pocket's own page, kept at the right edge however wide it is. */
@Composable
fun HeroBubbles(color: Color, modifier: Modifier) = Canvas(modifier) {
    val shift = size.width - 390.dp.toPx()
    clipRect {
        HERO.forEach { drawCircle(color.tint(it.share), it.r.dp.toPx(), Offset(it.x.dp.toPx() + if (it.x > 195) shift else 0f, it.y.dp.toPx())) }
    }
}

/** The icon, inside a ring that fills up to the goal when there is one. */
@Composable
fun GoalRing(pocket: Pocket, size: Int, line: Float, glyphSize: Int) {
    Box(Modifier.size(size.dp), Alignment.Center) {
        if (pocket.goal > 0) Canvas(Modifier.size(size.dp)) {
            val inset = (size / 23f).dp.toPx()
            val box = Size(this.size.width - 2 * inset, this.size.height - 2 * inset)
            drawArc(pocket.fill.tint(LIGHT), 0f, 360f, false, Offset(inset, inset), box, style = Stroke(line.dp.toPx()))
            drawArc(Palette.Ink, -90f, 3.6f * pocket.percent, false, Offset(inset, inset), box, style = Stroke(line.dp.toPx()))
        }
        Icon(pocket.glyph, glyphSize, Palette.Ink)
    }
}

/** 138 dp at the normal font size, and as much more as its text grows. */
@Composable
fun tileHeight(): Dp = with(LocalDensity.current) { maxOf(138.dp, 44.dp + 94.sp.toDp()) }

/** One pocket as home shows it. `zoom` draws the whole tile larger, for the preview while dressing it. */
@Composable
fun PocketTile(pocket: Pocket, money: Money, modifier: Modifier = Modifier, zoom: Float = 1f) {
    val base = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(base.density * zoom, base.fontScale)) {
        Box(modifier.height(tileHeight()).clip(rounded(26)).background(pocket.fill)) {
            TileBubbles(pocket.fill, Modifier.matchParentSize())
            Text(
                pocket.name, Modifier.padding(start = 16.dp, top = 13.dp, end = 58.dp), Palette.Ink,
                maxLines = 2, overflow = TextOverflow.Ellipsis, style = type(16, Bold, 1.35f),
            )
            Box(Modifier.align(Alignment.TopEnd).offset((-9).dp, 11.dp)) { GoalRing(pocket, 46, 3.5f, 24) }
            Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 16.dp, end = 14.dp, bottom = 12.dp)) {
                Fit(money.balanceNumber(pocket.balance), type(27, Bold, 1.2f), Modifier.fillMaxWidth(), Palette.Ink)
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
                    Fit(money.balanceOther(pocket.balance).orEmpty(), type(14, line = 1.35f), Modifier.weight(1f), Palette.Ink)
                    if (pocket.goal > 0) Text("${pocket.percent}%", color = Palette.Ink, style = type(14, Bold, 1.35f))
                }
            }
        }
    }
}

/** A pocket as one coloured line: what a payment or a move takes from or puts into. */
@Composable
fun PocketBar(pocket: Pocket, role: String?, amount: String?, chevron: Boolean = false, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.tap(rounded(22), onClick = onClick) else Modifier.clip(rounded(22)))
            .background(pocket.fill).heightIn(min = 66.dp).padding(horizontal = 16.dp, vertical = 6.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Icon(pocket.glyph, 26, Palette.Ink)
        Column(Modifier.weight(1f)) {
            if (role != null) Text(role, color = Palette.Ink, style = type(13, line = 1.4f))
            Text(pocket.name, color = Palette.Ink, style = type(17, Bold, 1.4f))
        }
        if (amount != null) Fit(amount, type(16, Bold), Modifier.weight(1f), Palette.Ink, TextAlign.End)
        if (chevron) Icon(Glyph.Chev, 22, Palette.Ink, 2f)
    }
}

/** One line of history. `inside` is the pocket whose list it is in, which changes how a move reads. */
@Composable
fun TxRow(app: AppState, tx: Tx, inside: String?) {
    val money = app.money
    val move = tx.kind == TxKind.MOVE
    val incoming = tx.kind == TxKind.IN || (move && inside != null && inside == tx.toPocket)
    val at = BangkokTime(tx.at)
    val to = tx.toPocket ?: LOOSE
    val title = when {
        move && inside == null -> "${app.nameOf(tx.pocket)} → ${app.nameOf(to)}"
        move -> if (incoming) t("ย้ายมาจาก${app.nameOf(tx.pocket)}", "Moved from ${app.nameOf(tx.pocket)}") else t("ย้ายไป${app.nameOf(to)}", "Moved to ${app.nameOf(to)}")
        else -> tx.title.ifEmpty { if (incoming) t("เงินเข้า", "Received") else t("จ่ายเงิน", "Payment") }
    }
    val under = (if (inside != null) "${at.dayLabel(app.now())} " else "") + at.time + if (inside != null || move) "" else " · ${app.nameOf(tx.pocket)}"
    val amount = tx.amount + tx.fee
    val sign = if (move && inside == null) "" else if (incoming) "+" else "−"
    Row(
        Modifier.fillMaxWidth().heightIn(min = 68.dp).padding(14.dp, 10.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).border(1.dp, Palette.Edge, CircleShape), Alignment.Center) {
            Icon(if (move) Glyph.Swap else if (incoming) Glyph.Down else Glyph.Up, 20, stroke = 2f)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = type(15, Bold, 1.4f))
            Text(under, color = Palette.Dim, style = type(13, line = 1.4f))
            if (tx.state == TxState.CHECKING) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Glyph.Clock, 16, Palette.Warn, 2f)
                Text(if (tx.fee > 0) t("กำลังตรวจสอบ · รวมค่าธรรมเนียมไม่เกิน ${money.full(tx.fee)}", "Checking · includes up to ${money.full(tx.fee)} in fees") else t("กำลังตรวจสอบ", "Checking"), color = Palette.Warn, style = type(13, line = 1.4f))
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(if (money.hidden) HIDDEN else sign + money.full(amount), style = type(15, Bold, 1.4f))
            money.balanceOther(amount)?.let { Text(it, color = Palette.Dim, style = type(13, line = 1.4f)) }
        }
    }
}

@Composable
fun HideButton(app: AppState, color: Color = Palette.Text) =
    IconButton(if (app.hidden) Glyph.Eyeoff else Glyph.Eye, if (app.hidden) t("แสดงยอดเงิน", "Show balance") else t("ซ่อนยอดเงิน", "Hide balance"), color) { app.hidden = !app.hidden }
