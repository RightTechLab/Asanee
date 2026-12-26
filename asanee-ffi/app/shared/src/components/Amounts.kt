package com.asanee.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.asanee.ffi.qr

/** The amount being typed, which a tap turns into the other unit. */
@Composable
fun AmountEntry(amount: Amount, money: Money, onSwap: () -> Unit) {
    val text = amount.exact?.let(money::number) ?: grouped(amount.typed)
    val color = if (amount.text.isEmpty()) Palette.Dim else Palette.Text
    Column(
        Modifier.fillMaxWidth().tap(rounded(16), money.hasBaht, t("สลับหน่วยที่ใช้ใส่จำนวน", "Switch the unit you type in"), onClick = onSwap).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BigAmount(text, money.unit, 46, 1.2f, color)
        money.other(amount.sats(money))?.let { OtherUnit(it) }
    }
}

@Composable
fun OtherUnit(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = Palette.Dim)
        Icon(Glyph.Swap, 18, Palette.Dim, 2f)
    }
}

@Composable
fun Keypad(onKey: (String) -> Unit) {
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
        listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "000", "0", Amount.DELETE).chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
                row.forEach { key ->
                    Box(
                        Modifier.weight(1f).tap(rounded(16)) { onKey(key) }.background(Palette.Card).heightIn(min = 52.dp)
                            .then(if (key == Amount.DELETE) Modifier.semantics { contentDescription = t("ลบ", "Delete") } else Modifier),
                        Alignment.Center,
                    ) {
                        if (key == Amount.DELETE) Icon(Glyph.Del, 26) else Text(key, style = type(23, Medium))
                    }
                }
            }
        }
    }
}

/** Dark on white whatever the theme, with the four quiet modules scanners need. */
@Composable
fun QrCode(text: String, label: String, width: Int) {
    val code = remember(text) { qr(text) }
    Box(
        Modifier.widthIn(max = width.dp).fillMaxWidth().aspectRatio(1f).background(Color.White, rounded(28)).padding(6.dp)
            .semantics { contentDescription = label; role = Role.Image },
    ) {
        if (code == null) return@Box Text(t("ข้อมูลยาวเกินกว่าจะทำเป็น QR ใช้ปุ่มคัดลอกแทน", "This is too long for a QR. Use the copy button instead."), Modifier.align(Alignment.Center).padding(24.dp), Palette.Ink, textAlign = TextAlign.Center)
        val size = code.size.toInt()
        Canvas(Modifier.fillMaxSize()) {
            // Whole pixels per module, so no module edge is blurred.
            val module = (this.size.width / (size + 2 * QUIET)).toInt().toFloat()
            val start = (this.size.width - module * size) / 2
            for (y in 0 until size) {
                var x = 0
                while (x < size) {
                    val from = x
                    while (x < size && code.dark[y * size + x]) x++
                    if (x > from) drawRect(Palette.Ink, Offset(start + from * module, start + y * module), Size((x - from) * module, module))
                    x++
                }
            }
        }
    }
}

private const val QUIET = 4
