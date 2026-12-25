package com.asanee.app

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import kotlinx.coroutines.delay

/** Forms and lists stay readable on a tablet instead of stretching across it. */
val PageWidth = 560.dp

/** Room under the last thing on screen: the design's own, the system bar's, or the keyboard's. */
@Composable
fun bottomSpace(least: Dp): Dp {
    val bar = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()
    return if (WindowInsets.ime.asPaddingValues().calculateBottomPadding() > 0.dp) bar + 10.dp else max(bar, least)
}

@Composable
fun Modifier.topSafe() = windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))

/** A column that scrolls, and is at least as tall as its space so a weighted spacer can push things down. */
@Composable
fun ScrollBody(modifier: Modifier, padding: PaddingValues, gap: Int, content: @Composable ColumnScope.() -> Unit) {
    BoxWithConstraints(modifier) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(padding),
            Arrangement.spacedBy(gap.dp),
            content = content,
        )
    }
}

@Composable
fun Header(title: String, onBack: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(Glyph.Prev, t("กลับ", "Back"), size = 26, onClick = onBack) else Spacer(Modifier.size(48.dp))
        Text(title, Modifier.weight(1f).semantics { heading() }, textAlign = TextAlign.Center, style = type(18, Bold))
        Spacer(Modifier.size(48.dp))
    }
}

/** A header, a scrolling body and the page's buttons at the bottom. `pinned` stays above what scrolls. */
@Composable
fun Page(
    title: String,
    onBack: (() -> Unit)?,
    gap: Int,
    side: Int = 16,
    frozen: Boolean = false,
    pinned: (@Composable ColumnScope.() -> Unit)? = null,
    footer: (@Composable ColumnScope.() -> Unit)? = null,
    body: @Composable ColumnScope.() -> Unit,
) {
    Box(Modifier.fillMaxSize().topSafe(), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = PageWidth).fillMaxSize()) {
            Header(title, onBack)
            if (pinned != null) Column(Modifier.frozen(frozen), content = pinned)
            val bottom = if (footer == null) bottomSpace(16.dp) else 16.dp
            ScrollBody(Modifier.weight(1f).frozen(frozen), PaddingValues(side.dp, if (pinned == null) 10.dp else 4.dp, side.dp, bottom), gap, body)
            if (footer != null) Footer(footer)
        }
    }
}

@Composable
fun Footer(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().padding(16.dp, 10.dp, 16.dp, bottomSpace(30.dp)), Arrangement.spacedBy(10.dp), content = content)

/** A result or a wait: one mark, one title, and what to do next. */
@Composable
fun Outcome(
    title: String,
    text: String?,
    mark: @Composable () -> Unit,
    urgent: Boolean = false,
    top: @Composable ColumnScope.() -> Unit = {},
    footer: @Composable ColumnScope.() -> Unit = {},
    under: @Composable ColumnScope.() -> Unit = {},
    more: @Composable ColumnScope.() -> Unit = {},
) {
    Box(Modifier.fillMaxSize().topSafe(), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = PageWidth).fillMaxSize()) {
            top()
            BoxWithConstraints(Modifier.weight(1f)) {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(24.dp, 16.dp, 24.dp, 0.dp),
                    Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
                    Alignment.CenterHorizontally,
                ) {
                    mark()
                    Column(Modifier.announced(urgent), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(title, Modifier.semantics { heading() }, style = type(28, Bold, 1.35f), textAlign = TextAlign.Center)
                        if (text != null) Text(text, color = Palette.Dim, textAlign = TextAlign.Center)
                        under()
                    }
                    more()
                }
            }
            Footer(footer)
        }
    }
}

@Composable
fun Mark(glyph: Glyph, color: Color) {
    Box(Modifier.size(112.dp).background(Palette.Card, CircleShape), Alignment.Center) { Icon(glyph, 68, color, 1.7f) }
}

/** Turns, or stands still where the user asked for less motion. */
@Composable
fun Spinner(still: Boolean, size: Int = 88, ink: Color = Palette.Glow, track: Color = Palette.Line) {
    val turn = if (still) 0f else {
        val angle by rememberInfiniteTransition().animateFloat(0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)))
        angle
    }
    Canvas(Modifier.size(size.dp)) {
        val width = this.size.width
        val inset = width * 6 / 88
        val box = Size(width - 2 * inset, width - 2 * inset)
        val stroke = Stroke(width * (if (size < 40) 11 else 7) / 88, cap = StrokeCap.Round)
        drawArc(track, 0f, 360f, false, Offset(inset, inset), box, style = stroke)
        drawArc(ink, turn - 90f, 90f, false, Offset(inset, inset), box, style = stroke)
    }
}

/**
 * Starts something that waits for a server. While `on` it says so itself: `waiting`, and after a few seconds that the
 * server is slow, so that nobody takes the app for stuck.
 */
@Composable
fun WorkButton(
    app: AppState,
    text: String,
    waiting: String,
    on: Boolean,
    enabled: Boolean = true,
    kind: ButtonKind = ButtonKind.Main,
    glyph: Glyph? = null,
    onClick: () -> Unit,
) {
    var slow by remember(on) { mutableStateOf(false) }
    LaunchedEffect(on) {
        if (on) {
            delay(SLOW_AFTER)
            slow = true
        }
    }
    AppButton(
        when {
            !on -> text
            slow -> t("เซิร์ฟเวอร์ตอบช้า รออีกนิด", "The server is slow. Still waiting")
            else -> waiting
        },
        if (on) Modifier.fillMaxWidth().announced() else Modifier.fillMaxWidth(),
        kind, enabled && !app.busy && !on, glyph,
        lit = on || (enabled && !app.busy),
        mark = if (on) ({ ink -> Spinner(app.platform.reduceMotion, 22, ink, ink.copy(alpha = 0.25f)) }) else null,
        onClick = onClick,
    )
}

private const val SLOW_AFTER = 4_000L

/** Faded and deaf to touch while what it shows is being sent. */
@Composable
private fun Modifier.frozen(on: Boolean): Modifier {
    val focus = LocalFocusManager.current
    LaunchedEffect(on) { if (on) focus.clearFocus() }
    if (!on) return this
    return alpha(0.5f).pointerInput(Unit) {
        awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
    }
}

/** A panel from the bottom over a dimmed page. */
@Composable
fun BottomSheet(title: String, onClose: () -> Unit, gap: Int = 0, align: Alignment.Horizontal = Alignment.Start, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), Alignment.BottomCenter) {
        Box(
            Modifier.fillMaxSize().background(Palette.Ink.copy(alpha = if (Palette.light) 0.5f else 0.78f))
                .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClose)
                .semantics { contentDescription = t("ปิด", "Close") },
        )
        BoxWithConstraints(Modifier.topSafe(), Alignment.BottomCenter) {
            Column(
                Modifier.widthIn(max = PageWidth).fillMaxWidth().heightIn(max = maxHeight * 0.9f)
                    .background(Palette.Card, RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp))
                    .semantics { paneTitle = title }
                    .padding(16.dp, 24.dp, 16.dp, bottomSpace(30.dp)),
                Arrangement.spacedBy(gap.dp),
                align,
                content,
            )
        }
    }
}

/** Which of the two steps of making a pocket this is. */
@Composable
fun StepMark(step: Int) {
    Row(
        Modifier.fillMaxWidth().semantics { contentDescription = t("ขั้นที่ $step จาก 2", "Step $step of 2") },
        Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        repeat(2) { Box(Modifier.size(28.dp, 6.dp).background(if (it < step) Palette.Text else Palette.Line, rounded(3))) }
    }
}
