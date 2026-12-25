package com.asanee.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** The design's icons: strokes on a 24 by 24 grid. */
enum class Glyph(private val d: String) {
    Bag("M5 8h14l-1 12H6zM9 8V6a3 3 0 0 1 6 0v2"),
    Case("M4 8h16v11H4zM9 8V5h6v3M9 8v11M15 8v11"),
    Home("M4 11l8-7 8 7v9H4zM10 20v-6h4v6"),
    Brolly("M12 3v1M3 13a9 9 0 0 1 18 0zM12 13v5a2.5 2.5 0 0 0 5 0"),
    Gift("M4 11h16v9H4zM3 7h18v4H3zM12 7v13M12 7c-4 0-5-4-2.5-4S12 7 12 7zM12 7c4 0 5-4 2.5-4S12 7 12 7z"),
    Cup("M4 9h12v6a4 4 0 0 1-4 4H8a4 4 0 0 1-4-4zM16 10h2a2.5 2.5 0 0 1 0 5h-2M8 3v3M12 3v3"),
    Heart("M12 20s-8-5-8-11a4.5 4.5 0 0 1 8-2.8A4.5 4.5 0 0 1 20 9c0 6-8 11-8 11z"),
    Book("M4 5h6a2 2 0 0 1 2 2v13a2 2 0 0 0-2-2H4zM20 5h-6a2 2 0 0 0-2 2v13a2 2 0 0 1 2-2h6z"),
    Car("M4 16v-4l2-5h12l2 5v4zM4 12h16M7 16v3M17 16v3"),
    Leaf("M6 18C4 9 11 5 20 4c0 10-5 15-14 14zM4 21c2-6 5-9 10-12"),
    Phone("M7 3h10v18H7zM11 18h2"),
    Bowl("M3 11h18a9 9 0 0 1-18 0zM8 21h8M9 3v4M14 3v4"),
    Tray("M4 14l2-9h12l2 9v6H4zM4 14h5l1 2h4l1-2h5"),
    Down("M12 4v12M6.5 11l5.5 5.5L17.5 11M5 20h14"),
    Up("M12 17V5M6.5 10L12 4.5l5.5 5.5M5 20h14"),
    Swap("M8 4v15M8 19l-4-4M16 20V5M16 5l4 4"),
    Scan("M4 8V4h4M16 4h4v4M20 16v4h-4M8 20H4v-4M4 12h16"),
    Clock("M12 3.5a8.5 8.5 0 1 0 0 17 8.5 8.5 0 1 0 0-17M12 7v5l3.5 2"),
    Sliders("M4 7h9M18.600 7H20M4 17h1.400M10.600 17H20M13.400 7a2.600 2.600 0 1 0 5.200 0 2.600 2.600 0 1 0-5.200 0M5.400 17a2.600 2.600 0 1 0 5.200 0 2.600 2.600 0 1 0-5.200 0"),
    Eye("M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12zM9.2 12a2.8 2.8 0 1 0 5.6 0 2.8 2.8 0 1 0-5.6 0"),
    Eyeoff("M4 4l16 16M9.5 5.8A9.8 9.8 0 0 1 12 5.5c6 0 9.5 6.5 9.5 6.5a17 17 0 0 1-3 3.7M6 7.8A16 16 0 0 0 2.5 12S6 18.5 12 18.5a9 9 0 0 0 4-.9M10 10a2.8 2.8 0 0 0 4 4"),
    Plus("M12 5v14M5 12h14"),
    Prev("M15 5l-7 7 7 7"),
    Next("M9 5l7 7-7 7"),
    Chev("M5 9l7 7 7-7"),
    Tick("M5 12.5l4.5 4.5L19 7.500"),
    Okay("M12 3a9 9 0 1 0 0 18 9 9 0 1 0 0-18M8 12.5l2.7 2.7L16 9.5"),
    Cross("M8 3h8l5 5v8l-5 5H8l-5-5V8zM9 9l6 6M15 9l-6 6"),
    Warn("M12 4l9 16H3zM12 10v4M12 17v.1"),
    Info("M12 3a9 9 0 1 0 0 18 9 9 0 1 0 0-18M12 11v5M12 8v.1"),
    Nonet("M4 4l16 16M5 12a10 10 0 0 1 4-2.500M14 9.200a10 10 0 0 1 5 2.800M8.500 15.500a5 5 0 0 1 6 0M12 19v.1"),
    Pen("M4 20l1-4L16 5l3 3L8 19zM14 7l3 3"),
    Bin("M5 7h14M9 7V4h6v3M7 7l1 13h8l1-13M10 11v5M14 11v5"),
    Copy("M8 8h12v12H8zM16 8V4H4v12h4"),
    Tag("M4 4h8l8 8-8 8-8-8zM8 8v.1"),
    Link("M10 14a4 4 0 0 0 6 0l3-3a4 4 0 0 0-6-6l-1 1M14 10a4 4 0 0 0-6 0l-3 3a4 4 0 0 0 6 6l1-1"),
    Server("M4 4h16v7H4zM4 13h16v7H4zM8 7.500v.1M8 16.500v.1"),
    Bill("M6 3h12v18l-3-2-3 2-3-2-3 2zM9 8h6M9 12h6"),
    Person("M8 8a4 4 0 1 0 8 0 4 4 0 1 0-8 0M4 20a8 6 0 0 1 16 0"),
    Finger("M6 11a6 6 0 0 1 12 0v2M9 20c-2-3-2-5.500-2-7M12 11v3c0 3 .5 5 1.500 7M9.500 11.500a2.500 2.500 0 0 1 5 0V14c0 2 .5 4 1.500 5.500"),
    Key("M4 15a4 4 0 1 0 8 0 4 4 0 1 0-8 0M11 12l8-8M15 8l3 3"),
    Shield("M12 3l8 3v6c0 5-4 8-8 9-4-1-8-4-8-9V6zM12 8v5M12 16v.1"),
    Out("M10 5H5v14h14v-5M14 4h6v6M20 4l-9 9"),
    All("M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM13 13h7v7h-7z"),
    Del("M9 6h11v12H9l-6-6zM12.500 9.500l4 5M16.500 9.500l-4 5"),
    ;

    val path: Path by lazy { PathParser().parsePathString(d).toPath() }
}

/** The logo on a 48 by 48 grid: a lightning bolt, cut the way Mekha's cloud is. The cuts are holes, hence even-odd. */
private val LOGO: Path by lazy {
    PathParser().parsePathString(
        "M29.59 8.76L29.60 8.42L29.59 8.25L29.55 8.00L29.51 7.83L29.44 7.59L29.33 7.35L29.25 7.20L29.12 6.99L29.01 6.85L28.78 6.61" +
        "L28.65 6.49L28.45 6.34L28.16 6.17L28.00 6.10L27.76 6.01L27.43 5.94L27.09 5.90L26.92 5.90L26.67 5.92L26.42 5.97L26.25 6.01" +
        "L25.93 6.13L25.71 6.24L25.56 6.33L25.36 6.48L25.23 6.60L8.61 24.22L8.44 24.41L8.30 24.62L8.17 24.84L8.07 25.08L8.01 25.24" +
        "L7.97 25.40L7.92 25.65L7.91 25.82L7.90 26.08L7.91 26.25L7.95 26.50L8.01 26.75L8.07 26.91L8.17 27.15L8.25 27.30L8.38 27.51" +
        "L8.54 27.71L8.78 27.95L8.98 28.11L9.13 28.21L9.43 28.37L9.79 28.50L31.84 28.50L37.86 22.31L38.03 22.12L38.18 21.92" +
        "L38.31 21.70L38.41 21.47L38.50 21.23L38.55 20.98L38.59 20.73L38.60 20.48L38.59 20.22L38.55 19.97L38.51 19.81L38.46 19.65" +
        "L38.36 19.41L38.20 19.11L38.11 18.97L37.95 18.78L37.83 18.65L37.64 18.48L37.51 18.38L37.29 18.24L36.99 18.10L36.83 18.04" +
        "L36.59 17.97L36.34 17.92L36.00 17.90L28.07 17.90Z" +
        "M26.48 34.00L29.40 31.00L17.16 31.00L16.20 34.00Z" +
        "M14.50 39.29L14.43 39.62L14.40 39.96L14.42 40.30L14.48 40.63L14.58 40.95L14.73 41.26L14.91 41.55L15.13 41.81L15.38 42.03" +
        "L15.66 42.23L15.96 42.38L16.28 42.50L16.45 42.54L16.70 42.58L17.04 42.60L17.37 42.57L17.71 42.50L18.03 42.39L18.26 42.28" +
        "L18.54 42.09L18.80 41.87L24.04 36.50L15.39 36.50Z" +
        "M42.20 9.93L42.18 9.71L42.14 9.50L42.08 9.29L42.00 9.09L41.91 8.90L41.79 8.72L41.65 8.55L41.50 8.39L41.34 8.25L41.16 8.13" +
        "L40.97 8.03L40.77 7.94L40.57 7.87L40.36 7.83L40.14 7.80L39.93 7.80L39.71 7.82L39.50 7.86L39.29 7.92L39.09 8.00L38.90 8.09" +
        "L38.72 8.21L38.55 8.35L38.39 8.50L38.25 8.66L38.13 8.84L38.03 9.03L37.94 9.23L37.87 9.43L37.83 9.64L37.80 9.86L37.80 10.07" +
        "L37.82 10.29L37.86 10.50L37.92 10.71L38.00 10.91L38.09 11.10L38.21 11.28L38.35 11.45L38.50 11.61L38.66 11.75L38.84 11.87" +
        "L39.03 11.97L39.23 12.06L39.43 12.13L39.64 12.17L39.86 12.20L40.07 12.20L40.29 12.18L40.50 12.14L40.71 12.08L40.91 12.00" +
        "L41.10 11.91L41.28 11.79L41.45 11.65L41.61 11.50L41.75 11.34L41.87 11.16L41.97 10.97L42.06 10.77L42.13 10.57L42.17 10.36" +
        "L42.20 10.14Z",
    ).toPath().apply { fillType = PathFillType.EvenOdd }
}

/** `size` pixels wide, with its corner at the origin. */
fun DrawScope.drawLogo(size: Float) = scale(size / 48f, Offset.Zero) { drawPath(LOGO, Palette.Accent) }

/** Decorative too: the app's name stands beside it or below. */
@Composable
fun Logo(size: Int) {
    Canvas(Modifier.size(size.dp)) { drawLogo(this.size.width) }
}

/** Decorative: the button or the text beside it carries the meaning for a screen reader. */
@Composable
fun Icon(glyph: Glyph, size: Int, color: Color = Palette.Text, stroke: Float = 1.8f, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size.dp)) {
        scale(this.size.width / 24f, Offset.Zero) {
            drawPath(glyph.path, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** The icons a pocket can have, under the keys the core stores, with the name a screen reader says. */
val POCKET_ICONS: Map<String, Pair<Glyph, Words>> = linkedMapOf(
    "bag" to (Glyph.Bag to Words("ถุงช้อป", "Shopping bag")),
    "case" to (Glyph.Case to Words("กระเป๋าเดินทาง", "Suitcase")),
    "home" to (Glyph.Home to Words("บ้าน", "House")),
    "brolly" to (Glyph.Brolly to Words("ร่ม", "Umbrella")),
    "gift" to (Glyph.Gift to Words("ของขวัญ", "Gift")),
    "cup" to (Glyph.Cup to Words("แก้วกาแฟ", "Coffee cup")),
    "heart" to (Glyph.Heart to Words("หัวใจ", "Heart")),
    "book" to (Glyph.Book to Words("หนังสือ", "Book")),
    "car" to (Glyph.Car to Words("รถ", "Car")),
    "leaf" to (Glyph.Leaf to Words("ใบไม้", "Leaf")),
    "phone" to (Glyph.Phone to Words("มือถือ", "Phone")),
    "bowl" to (Glyph.Bowl to Words("ชามข้าว", "Rice bowl")),
)
