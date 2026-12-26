package com.asanee.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

fun rounded(radius: Int) = RoundedCornerShape(radius.dp)

fun Modifier.tap(shape: Shape, enabled: Boolean = true, label: String? = null, role: Role = Role.Button, onClick: () -> Unit) =
    clip(shape).clickable(enabled = enabled, onClickLabel = label, role = role, onClick = onClick)

fun Modifier.selectableTap(shape: Shape, on: Boolean, enabled: Boolean = true, onClick: () -> Unit) =
    clip(shape).selectable(selected = on, enabled = enabled, role = Role.RadioButton, onClick = onClick)

fun Modifier.dashed(color: Color, radius: Int) = drawBehind {
    val w = 1.5.dp.toPx()
    val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))
    drawRoundRect(color, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), CornerRadius(radius.dp.toPx()), Stroke(w, pathEffect = dash))
}

/** The outline around a chosen colour, two dp clear of it so it shows on any fill. */
fun Modifier.ring() = drawBehind {
    val out = 3.5.dp.toPx()
    drawRoundRect(
        Palette.Text, Offset(-out, -out), Size(size.width + 2 * out, size.height + 2 * out),
        CornerRadius(16.dp.toPx() + out), Stroke(3.dp.toPx()),
    )
}

/** Read out when it appears or changes. */
fun Modifier.announced(urgent: Boolean = false) =
    semantics(mergeDescendants = true) { liveRegion = if (urgent) LiveRegionMode.Assertive else LiveRegionMode.Polite }

/** One line that shrinks before it is cut, for amounts under a large system font. */
@Composable
fun Fit(text: String, style: TextStyle, modifier: Modifier = Modifier, color: Color = Palette.Text, align: TextAlign = TextAlign.Start) {
    BasicText(
        text,
        if (HIDDEN in text) modifier.semantics { contentDescription = t("ซ่อนยอดเงินไว้", "Balance hidden") } else modifier,
        style.copy(color = color, textAlign = align),
        maxLines = 1,
        softWrap = false,
        autoSize = TextAutoSize.StepBased(minFontSize = 9.sp, maxFontSize = style.fontSize, stepSize = 1.sp),
    )
}

/** A large number with its unit small beside it. Two texts, as autosize shrinks a span's own size twice. */
@Composable
fun BigAmount(number: String, unit: String, size: Int, line: Float, color: Color = Palette.Text) {
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
        Fit(number, type(size, Bold, line), Modifier.weight(1f, fill = false).alignByBaseline(), color)
        Text(unit, Modifier.alignByBaseline(), color, style = type(18, Medium), softWrap = false)
    }
}

enum class ButtonKind { Main, Outline, Light, Danger, DangerOutline }

private val ButtonKind.fill get() = when (this) {
    ButtonKind.Main -> Palette.Accent
    ButtonKind.Light -> Palette.Text
    ButtonKind.Danger -> Palette.Bad
    ButtonKind.Outline, ButtonKind.DangerOutline -> Color.Transparent
}
private val ButtonKind.ink get() = when (this) {
    ButtonKind.Main -> Palette.Ink
    ButtonKind.Light, ButtonKind.Danger -> Palette.Page
    ButtonKind.Outline -> Palette.Text
    ButtonKind.DangerOutline -> Palette.Bad
}
private val ButtonKind.edge get() = when (this) {
    ButtonKind.Outline -> Palette.Edge
    ButtonKind.DangerOutline -> Palette.Bad
    else -> Color.Transparent
}

@Composable
fun AppButton(
    text: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    kind: ButtonKind = ButtonKind.Main,
    enabled: Boolean = true,
    glyph: Glyph? = null,
    height: Int = 56,
    size: Int = 17,
    radius: Int = 28,
    glyphSize: Int = 22,
    lit: Boolean = enabled,
    mark: (@Composable (Color) -> Unit)? = null,
    onClick: () -> Unit,
) {
    val ink = if (lit) kind.ink else Palette.Dim
    val shape = rounded(radius)
    Row(
        modifier.tap(shape, enabled, onClick = onClick)
            .background(if (lit || kind.fill == Color.Transparent) kind.fill else Palette.Off)
            .border(1.dp, kind.edge, shape)
            .heightIn(min = height.dp)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        Alignment.CenterVertically,
    ) {
        if (mark != null) mark(ink)
        else if (glyph != null) Icon(glyph, glyphSize, ink, if (glyphSize < 24) 2f else 1.8f)
        Text(text, color = ink, style = type(size, Bold), textAlign = TextAlign.Center)
    }
}

@Composable
fun IconButton(glyph: Glyph, label: String, color: Color = Palette.Text, size: Int = 24, enabled: Boolean = true, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.size(48.dp).tap(CircleShape, enabled, onClick = onClick).semantics { contentDescription = label },
        Alignment.Center,
    ) { Icon(glyph, size, color, if (size <= 22) 2f else 1.8f) }
}

/** A choice among a few, filled when it is the one. */
@Composable
fun Chip(text: String, on: Boolean, modifier: Modifier = Modifier, icon: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    val shape = rounded(24)
    Row(
        modifier.selectableTap(shape, on, onClick = onClick)
            .background(if (on) Palette.Text else Color.Transparent)
            .border(1.dp, if (on) Palette.Text else Palette.Edge, shape)
            .heightIn(min = 48.dp)
            .padding(if (icon == null) PaddingValues(horizontal = 6.dp) else PaddingValues(start = 8.dp, end = 14.dp)),
        Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        Alignment.CenterVertically,
    ) {
        icon?.invoke()
        val ink = if (on) Palette.Page else Palette.Text
        // Chips with an icon sit in a row that scrolls, so they have all the width they want.
        if (icon == null) Fit(text, type(15, Bold), Modifier.weight(1f, fill = false), ink) else Text(text, color = ink, style = type(15, Bold), maxLines = 1)
    }
}

/** A short explanation with its icon in front. */
@Composable
fun Note(glyph: Glyph, text: String, color: Color = Palette.Dim, size: Int = 14, modifier: Modifier = Modifier) {
    Row(modifier, Arrangement.spacedBy(8.dp)) {
        Icon(glyph, 20, color, 2f)
        Text(text, color = color, style = type(size))
    }
}

/** A state of the whole screen: an outline, an icon and words, never colour alone. */
@Composable
fun Banner(glyph: Glyph, text: String, color: Color, modifier: Modifier = Modifier, urgent: Boolean = false, onClick: (() -> Unit)? = null, trailing: (@Composable RowScope.() -> Unit)? = null) {
    val shape = rounded(18)
    Row(
        modifier.fillMaxWidth().announced(urgent)
            .then(if (onClick != null) Modifier.tap(shape, onClick = onClick) else Modifier)
            .border(1.5.dp, color, shape)
            .heightIn(min = 48.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        Arrangement.spacedBy(10.dp),
        Alignment.CenterVertically,
    ) {
        Icon(glyph, 22, color, 2f)
        Text(text, Modifier.weight(1f), color = color, style = type(15, Medium))
        trailing?.invoke(this)
    }
}

@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.fillMaxWidth().clip(rounded(22)).background(Palette.Card), content = content)

@Composable
fun Line() = HorizontalDivider(thickness = 1.dp, color = Palette.Line)

/** A label and its value in a card. */
@Composable
fun Fact(label: String, value: String, strong: Boolean = false, last: Boolean = false) {
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Text(label, color = Palette.Dim)
        Text(value, Modifier.weight(1f), textAlign = TextAlign.End, style = type(16, if (strong) Bold else FontWeight.Normal))
    }
    if (!last) Line()
}

@Composable
fun Tile(glyph: Glyph, fill: Color, size: Dp, radius: Int, glyphSize: Int, stroke: Float = 1.8f) {
    Box(Modifier.size(size).background(fill, rounded(radius)), Alignment.Center) { Icon(glyph, glyphSize, if (fill == Palette.Text) Palette.Page else Palette.Ink, stroke) }
}
