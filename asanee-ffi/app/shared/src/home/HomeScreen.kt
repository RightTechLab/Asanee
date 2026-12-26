package com.asanee.app

import androidx.compose.ui.unit.max
import androidx.compose.foundation.layout.tappableElement
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.asanee.ffi.Pocket
import com.asanee.ffi.Snapshot
import com.asanee.ffi.TxKind
import kotlin.math.roundToInt

/** Money picked up with a long press. `at` is the finger, in the root's pixels; `over` is the pocket under it. */
private data class Drag(val from: String, val at: Offset, val over: String?)

private class DragBoard {
    var drag by mutableStateOf<Drag?>(null)
    val places = mutableStateMapOf<String, Rect>()

    fun moveTo(at: Offset) {
        val now = drag ?: return
        drag = now.copy(at = at, over = places.entries.find { it.key != now.from && at in it.value }?.key)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(app: AppState) {
    val snapshot = app.snapshot ?: return
    val board = remember { DragBoard() }
    val scroll = rememberScrollState()
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
        Column {
            PullToRefreshBox(app.refreshing && snapshot.refreshedAt != null, app::refresh, Modifier.weight(1f).topSafe()) {
                BoxWithConstraints(Modifier.fillMaxSize(), Alignment.TopCenter) {
                    val columns = if (maxWidth < 600.dp) 2 else if (maxWidth < 840.dp) 3 else 4
                    Column(
                        Modifier.widthIn(max = 960.dp).fillMaxWidth().verticalScroll(scroll).heightIn(min = maxHeight)
                            .then(if (snapshot.pockets.isEmpty()) Modifier.height(IntrinsicSize.Max) else Modifier).padding(16.dp, 0.dp, 16.dp, 24.dp),
                        Arrangement.spacedBy(12.dp),
                    ) {
                        TopBar(app)
                        Banners(app, snapshot)
                        if (snapshot.refreshedAt == null && app.refreshing) Loading() else {
                            Total(app, snapshot)
                            Loose(app, board)
                            if (snapshot.pockets.isEmpty()) NoPockets(app, Modifier.weight(1f)) else Pockets(app, snapshot.pockets, board, columns)
                        }
                    }
                }
            }
            NavBar(app)
        }
        board.drag?.let { Dragging(app, it, origin) }
    }
    ScrollWhileDragging(board, scroll)
}

/** A finger held near the top or bottom edge brings the pockets beyond it into reach. */
@Composable
private fun ScrollWhileDragging(board: DragBoard, scroll: ScrollState) {
    val dragging = board.drag != null
    LaunchedEffect(dragging) {
        while (dragging) {
            withInfiniteAnimationFrameNanos { }
            val at = board.drag?.at ?: break
            val edge = scroll.viewportSize * 0.12f
            val step = if (at.y < edge) -EDGE_SPEED else if (at.y > scroll.viewportSize - edge) EDGE_SPEED else 0f
            if (step != 0f && scroll.dispatchRawDelta(step) != 0f) board.moveTo(at)
        }
    }
}

private const val EDGE_SPEED = 14f

@Composable
private fun TopBar(app: AppState) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.padding(start = 4.dp)) { Logo(32) }
        Text(t("อัสนี", "Asanee"), Modifier.weight(1f).padding(start = 8.dp).semantics { heading() }, style = type(20, Bold))
        HideButton(app)
        IconButton(Glyph.Clock, t("ประวัติรวม", "All history"), onClick = app::openHistory)
        IconButton(Glyph.Sliders, t("ตั้งค่า", "Settings")) { app.push(Screen.Settings) }
    }
}

@Composable
private fun Banners(app: AppState, snapshot: Snapshot) {
    val seen = snapshot.refreshedAt?.let { t("ยอดล่าสุดเมื่อ ${timeLabel(it, app.now())}", "Balance as of ${timeLabel(it, app.now())}") }
    if (app.offline) Banner(Glyph.Nonet, listOfNotNull(t("ออฟไลน์", "Offline"), seen).joinToString(" · "), Palette.Warn)
    if (app.expired) Row(
        Modifier.fillMaxWidth().announced().tap(rounded(18), onClick = app::reconnect).border(1.5.dp, Palette.Bad, rounded(18))
            .heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 6.dp),
        Arrangement.spacedBy(10.dp),
        Alignment.CenterVertically,
    ) {
        Icon(Glyph.Cross, 22, Palette.Bad, 2f)
        Column(Modifier.weight(1f)) {
            Text(t("การเชื่อมต่อหมดอายุ", "Connection expired"), color = Palette.Bad, style = type(15, Medium, 1.4f))
            if (seen != null) Text(seen, color = Palette.Dim, style = type(13, Medium, 1.4f))
        }
        Text(t("เชื่อมใหม่", "Reconnect"), style = type(15, Bold))
    }
    snapshot.checking.forEach { tx ->
        Banner(
            Glyph.Clock, t("กำลังตรวจสอบ ${app.money.full(tx.amount)} อย่าเพิ่ง${if (tx.kind == TxKind.MOVE) "ย้าย" else "จ่าย"}ซ้ำ", "Checking ${app.money.full(tx.amount)}. Don't ${if (tx.kind == TxKind.MOVE) "move it" else "pay"} again yet."), Palette.Warn,
            onClick = { app.openChecking(tx) }, trailing = { Icon(Glyph.Next, 18, Palette.Warn, 2f) },
        )
    }
}

@Composable
private fun Loading() {
    @Composable
    fun Bone(width: Int, height: Int, radius: Int) = Box(Modifier.size(width.dp, height.dp).background(Palette.Off, rounded(radius)))
    Column(Modifier.announced(), Arrangement.spacedBy(12.dp)) {
        Column(Modifier.fillMaxWidth().heightIn(min = 82.dp), Arrangement.spacedBy(10.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            Bone(220, 38, 12)
            Text(t("กำลังโหลดยอดเงิน…", "Loading your balance…"), color = Palette.Dim, style = type(15))
        }
        Box(Modifier.fillMaxWidth().height(64.dp).background(Palette.Card, rounded(22)))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(2) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    repeat(2) {
                        Column(Modifier.weight(1f).height(138.dp).background(Palette.Card, rounded(26)).padding(16.dp), Arrangement.spacedBy(8.dp)) {
                            Bone(70, 14, 7)
                            Spacer(Modifier.weight(1f))
                            Bone(110, 24, 9)
                            Bone(60, 12, 6)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Total(app: AppState, snapshot: Snapshot) {
    val money = app.money
    Column(
        Modifier.fillMaxWidth().tap(rounded(16), money.hasBaht, t("สลับหน่วยเงิน", "Switch currency"), onClick = app::swapUnit),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BigAmount(money.balanceNumber(snapshot.total), money.unit, 50, 1.15f)
        money.balanceOther(snapshot.total)?.let { OtherUnit(it) }
    }
}

/** Marks where a pocket is, and lets a long press pick its money up. */
@Composable
private fun Modifier.draggableMoney(app: AppState, board: DragBoard, id: String, enabled: Boolean): Modifier {
    val haptics = LocalHapticFeedback.current
    val canDrag by rememberUpdatedState(enabled)
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    return onGloballyPositioned { place[0] = it; board.places[id] = it.boundsInRoot() }
        .pointerInput(id) {
            fun root(at: Offset) = place[0]?.takeIf { it.isAttached }?.localToRoot(at) ?: at
            detectDragGesturesAfterLongPress(
                onDragStart = {
                    if (canDrag && !app.blocked(Need.Move)) {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        board.drag = Drag(id, root(it), null)
                    }
                },
                onDrag = { change, _ -> change.consume(); board.moveTo(root(change.position)) },
                onDragCancel = { board.drag = null },
                onDragEnd = {
                    val done = board.drag
                    board.drag = null
                    if (done?.over != null) app.openMove(done.from, done.over)
                },
            )
        }
}

@Composable
private fun Loose(app: AppState, board: DragBoard) {
    val money = app.money
    val loose = app.pocket(LOOSE)
    val over = board.drag?.over == LOOSE
    val short = loose.balance < 0
    Row(
        Modifier.fillMaxWidth().alpha(if (board.drag?.from == LOOSE) 0.35f else 1f)
            .then(if (over) Modifier.border(3.dp, Palette.Text, rounded(22)) else Modifier.dashed(Palette.Edge, 22))
            .tap(rounded(22)) { if (short) app.openMove(to = LOOSE) else app.openMove(from = LOOSE) }
            .draggableMoney(app, board, LOOSE, loose.balance > 0)
            .heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 6.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Icon(Glyph.Tray, 26)
        Column(Modifier.weight(1.4f)) {
            Text(t("เงินที่ยังไม่จัดกระเป๋า", "Unsorted"), style = type(15, Bold, 1.4f))
            Text(if (short) t("มีการใช้เงินจากแอปอื่น ย้ายเงินกลับมาให้พอดี", "Spent from another app. Move money back to cover it.") else t("ลากไปใส่กระเป๋า หรือแตะ", "Drag it to a pocket, or tap"), color = Palette.Dim, style = type(13, line = 1.4f))
        }
        Column(Modifier.weight(1f)) {
            Fit(money.balanceNumber(loose.balance), type(20, Bold, 1.35f), Modifier.fillMaxWidth(), align = TextAlign.End)
            money.balanceOther(loose.balance)?.let { Fit(it, type(13, line = 1.4f), Modifier.fillMaxWidth(), Palette.Dim, TextAlign.End) }
        }
    }
}

@Composable
private fun Pockets(app: AppState, pockets: List<Pocket>, board: DragBoard, columns: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        (pockets + null).chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { pocket ->
                    if (pocket != null) DraggablePocket(app, pocket, board, Modifier.weight(1f))
                    else CreateTile(app, Modifier.weight(1f))
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** The empty place after the last pocket, as tall as one. */
@Composable
private fun CreateTile(app: AppState, modifier: Modifier) {
    val shape = rounded(26)
    Column(
        modifier.tap(shape, onClick = app::openCreate).border(1.dp, Palette.Edge, shape).heightIn(min = tileHeight()).padding(8.dp),
        Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        Alignment.CenterHorizontally,
    ) {
        Icon(Glyph.Plus, 28)
        Text(t("สร้างกระเป๋า", "New pocket"), style = type(16, Bold), textAlign = TextAlign.Center)
    }
}

@Composable
private fun DraggablePocket(app: AppState, pocket: Pocket, board: DragBoard, modifier: Modifier) {
    val drag = board.drag
    Box(
        modifier.alpha(if (drag?.from == pocket.id) 0.35f else 1f)
            .tap(rounded(26)) { app.openPocket(pocket.id) }
            .draggableMoney(app, board, pocket.id, pocket.balance > 0),
    ) {
        PocketTile(pocket, app.money, Modifier.fillMaxWidth())
        if (drag?.over == pocket.id) Box(
            Modifier.matchParentSize().background(Palette.Page).border(3.dp, Palette.Text, rounded(26)).padding(bottom = 14.dp),
            Alignment.BottomCenter,
        ) { Text(t("วางที่นี่", "Drop here"), style = type(17, Bold)) }
    }
}

@Composable
private fun NoPockets(app: AppState, modifier: Modifier) {
    Column(
        modifier.fillMaxWidth().background(Palette.Card, rounded(28)).padding(24.dp),
        Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
        Alignment.CenterHorizontally,
    ) {
        Canvas(Modifier.size(150.dp, 92.dp)) {
            drawCircle(POCKET_COLORS[7].second, 36.dp.toPx(), Offset(46.dp.toPx(), 52.dp.toPx()))
            drawCircle(POCKET_COLORS[4].second, 30.dp.toPx(), Offset(98.dp.toPx(), 38.dp.toPx()))
            drawCircle(POCKET_COLORS[0].second, 18.dp.toPx(), Offset(112.dp.toPx(), 72.dp.toPx()))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(t("ยังไม่มีกระเป๋า", "No pockets yet"), style = type(20, Bold))
            Text(t("ลองเริ่มจากเรื่องที่อยากเก็บสักเรื่อง เช่น เก็บเที่ยว", "Start with one thing you want to save for, like a trip"), color = Palette.Dim, textAlign = TextAlign.Center)
        }
        AppButton(t("สร้างกระเป๋าแรก", "Create your first pocket"), kind = ButtonKind.Light, onClick = app::openCreate)
    }
}

@Composable
private fun NavBar(app: AppState) {
    @Composable
    fun Side(glyph: Glyph, text: String, modifier: Modifier, onClick: () -> Unit) = Column(
        modifier.tap(rounded(16), onClick = onClick).heightIn(min = 64.dp),
        Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
        Alignment.CenterHorizontally,
    ) {
        Icon(glyph, 26)
        Text(text, style = type(15, Bold, 1.4f))
    }
    // The word under the round button hangs below the row. Android's three buttons would cover it, a gesture bar does not.
    val buttons = WindowInsets.tappableElement.asPaddingValues().calculateBottomPadding()
    val bottom = max(bottomSpace(32.dp), if (buttons > 0.dp) buttons + 16.dp else 0.dp)
    Column(Modifier.fillMaxWidth().background(Palette.Card), horizontalAlignment = Alignment.CenterHorizontally) {
        Line()
        Row(Modifier.widthIn(max = PageWidth).padding(24.dp, 10.dp, 24.dp, bottom)) {
            Side(Glyph.Down, t("รับ", "Receive"), Modifier.weight(1f)) { app.openReceive() }
            Box(Modifier.width(88.dp).height(64.dp), Alignment.TopCenter) {
                Column(
                    Modifier.wrapContentHeight(Alignment.Top, unbounded = true).offset(y = (-26).dp).tap(rounded(34), onClick = { app.openScan() }),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.size(80.dp).background(Palette.Page, CircleShape).padding(6.dp).background(Palette.Accent, CircleShape), Alignment.Center) {
                        Icon(Glyph.Scan, 30, Palette.Ink)
                    }
                    Text(t("สแกน", "Scan"), style = type(15, Bold, 1.4f))
                }
            }
            Side(Glyph.Up, t("จ่าย", "Pay"), Modifier.weight(1f), app::openPaste)
        }
    }
}

@Composable
private fun Dragging(app: AppState, drag: Drag, origin: Offset) {
    val held = app.pocket(drag.from)
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier.offset { IntOffset((drag.at.x - origin.x - 87.dp.toPx()).roundToInt(), (drag.at.y - origin.y - 92.dp.toPx()).roundToInt()) }
                .width(174.dp).heightIn(min = 100.dp).background(held.fill, rounded(26)).border(3.dp, Palette.Text, rounded(26)).padding(19.dp, 17.dp)
                .clearAndSetSemantics { },
            Arrangement.SpaceBetween,
        ) {
            Fit(held.name, type(15, Bold), Modifier.fillMaxWidth(), Palette.Ink)
            Fit(app.money.balanceNumber(held.balance), type(24, Bold, 1.2f), Modifier.fillMaxWidth(), Palette.Ink)
        }
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().heightIn(min = 134.dp)
                .background(Palette.Text, RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)).padding(24.dp, 0.dp, 24.dp, 20.dp).announced(),
            Alignment.Center,
        ) {
            Text(
                if (drag.over != null) t("ปล่อยเพื่อย้ายไป${app.nameOf(drag.over)}", "Let go to move to ${app.nameOf(drag.over)}") else t("ลากไปวางบนกระเป๋าปลายทาง", "Drag onto the pocket to move to"),
                color = Palette.Page, textAlign = TextAlign.Center, style = type(18, Bold),
            )
        }
    }
}
