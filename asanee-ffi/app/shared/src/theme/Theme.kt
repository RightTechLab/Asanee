package com.asanee.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.asanee.app.resources.Res
import com.asanee.app.resources.ibmplexsansthai_medium
import com.asanee.app.resources.ibmplexsansthai_regular
import com.asanee.app.resources.ibmplexsansthai_semibold
import com.asanee.ffi.Theme
import org.jetbrains.compose.resources.Font

/** The colours of one mode. */
private class Shades(
    val page: Color, val card: Color, val line: Color, val edge: Color, val text: Color, val dim: Color,
    val accent: Color, val glow: Color, val off: Color, val good: Color, val warn: Color, val bad: Color,
)

private val DARK = Shades(
    page = Color(0xFF120A12), card = Color(0xFF25121F), line = Color(0xFF4A1830), edge = Color(0xFF93657A), text = Color(0xFFFFF1DE), dim = Color(0xFFD3ACA6),
    accent = Color(0xFFF08A4B), glow = Color(0xFFFFD9A0), off = Color(0xFF38192C), good = Color(0xFF7ADB8E), warn = Color(0xFFFFE04D), bad = Color(0xFFFF6A6A),
)

/** The design has no light mode. This is its cream and plum with their places swapped. Words keep 4.5 to 1 and edges 3 to 1. */
private val LIGHT = Shades(
    page = Color(0xFFFFF6EA), card = Color(0xFFFBE6D3), line = Color(0xFFEBCDB8), edge = Color(0xFFA0707F), text = Color(0xFF34101F), dim = Color(0xFF7A4A55),
    accent = Color(0xFFD4652A), glow = Color(0xFFB84E14), off = Color(0xFFEFD5C1), good = Color(0xFF1F7038), warn = Color(0xFF855000), bad = Color(0xFFB3242B),
)

/** What the app is drawn with. Whatever has read a colour is drawn again when the mode changes. */
object Palette {
    var light by mutableStateOf(false)
        internal set
    private val now get() = if (light) LIGHT else DARK

    /** On the accent, a pocket's colour or a QR's white, which are light enough for it in both modes. */
    val Ink = Color(0xFF120A12)
    /** Behind everything, and on top of whatever is filled with [Text] or [Bad]. */
    val Page get() = now.page
    val Card get() = now.card
    val Line get() = now.line
    val Edge get() = now.edge
    val Text get() = now.text
    val Dim get() = now.dim
    val Accent get() = now.accent
    val Glow get() = now.glow
    val Off get() = now.off
    val Good get() = now.good
    val Warn get() = now.warn
    val Bad get() = now.bad
}

/** Name and colour, in the order the core's `color` index counts. */
val POCKET_COLORS = listOf(
    Words("ทราย", "Sand") to Color(0xFFEAD2B0),
    Words("ดินเผา", "Clay") to Color(0xFFC9603F),
    Words("กลีบบัว", "Lotus") to Color(0xFFF7AFC4),
    Words("บานเย็น", "Magenta") to Color(0xFFC465A6),
    Words("ลาเวนเดอร์", "Lavender") to Color(0xFFBE9EEA),
    Words("คราม", "Indigo") to Color(0xFF7780DB),
    Words("ฟ้าหลังฝน", "Sky") to Color(0xFFA3DAF4),
    Words("น้ำทะเล", "Sea") to Color(0xFF5FAFAC),
)

/** This colour at `share`, the rest white. Compose's own lerp mixes in Oklab, which is not what the design used. */
fun Color.tint(share: Float) = Color(red * share + 1 - share, green * share + 1 - share, blue * share + 1 - share)

val Medium = FontWeight.Medium
/** The design's 600 and its 700: no bolder weight is bundled. */
val Bold = FontWeight.SemiBold

/** The theme's text at another size. A bare `TextStyle` would drop its family and colour, as `Text` does not merge. */
@Composable
fun type(size: Int, weight: FontWeight = FontWeight.Normal, line: Float = 1.5f) =
    LocalTextStyle.current.merge(TextStyle(fontSize = size.sp, fontWeight = weight, lineHeight = line.em))

@Composable
fun AsaneeTheme(theme: Theme, content: @Composable () -> Unit) {
    // Before anything below reads a colour, so no frame mixes the two.
    val light = when (theme) {
        Theme.SYSTEM -> !isSystemInDarkTheme()
        Theme.LIGHT -> true
        Theme.DARK -> false
    }
    if (Palette.light != light) Palette.light = light
    val family = FontFamily(
        Font(Res.font.ibmplexsansthai_regular, FontWeight.Normal),
        Font(Res.font.ibmplexsansthai_medium, FontWeight.Medium),
        Font(Res.font.ibmplexsansthai_semibold, FontWeight.SemiBold),
    )
    val colors = (if (light) lightColorScheme() else darkColorScheme()).copy(
        primary = Palette.Accent, onPrimary = Palette.Ink, background = Palette.Page, onBackground = Palette.Text,
        surface = Palette.Card, onSurface = Palette.Text, onSurfaceVariant = Palette.Dim, outline = Palette.Edge,
        outlineVariant = Palette.Line, error = Palette.Bad, onError = Palette.Page,
    )
    MaterialTheme(colorScheme = colors) {
        val base = TextStyle(
            fontSize = 16.sp,
            lineHeight = 1.5f.em,
            color = Palette.Text,
            fontFamily = family,
            fontFeatureSettings = "tnum",
            lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
        )
        CompositionLocalProvider(LocalTextStyle provides base, content = content)
    }
}
