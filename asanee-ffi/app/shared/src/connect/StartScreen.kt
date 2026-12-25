package com.asanee.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.asanee.ffi.Backend

/** Off until it has been tried with a real wallet. Accounts already connected this way keep working. */
private const val NWC_ON = false

private class Bubble(val x: Float, val y: Float, val r: Float, val color: Color)

private fun bubbles() = listOf(
    Bubble(318f, 52f, 120f, Palette.Card), Bubble(58f, 196f, 84f, Palette.Line), Bubble(300f, 92f, 58f, Color(0xFFC465A6)),
    Bubble(236f, 236f, 40f, Color(0xFFFFD9A0)), Bubble(322f, 214f, 26f, Color(0xFF5FAFAC)),
    Bubble(204f, 68f, 20f, Color(0xFFBE9EEA)), Bubble(40f, 76f, 12f, Color(0xFFA3DAF4)),
    Bubble(124f, 150f, 86f, Palette.Page),
)

@Composable
fun StartScreen(app: AppState, screen: Screen.Start) {
    Box(Modifier.fillMaxSize(), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = PageWidth).fillMaxSize()) {
            // The picture runs under the status bar, so what scrolls begins below it.
            ScrollBody(Modifier.weight(1f), PaddingValues(bottom = 16.dp), 14) {
                Canvas(Modifier.fillMaxWidth().height(300.dp)) {
                    clipRect { scale(size.width / 390f, size.height / 300f, Offset.Zero) {
                        bubbles().forEach { drawCircle(it.color, it.r, Offset(it.x, it.y)) }
                        translate(46f, 72f) { drawLogo(156f) }
                    } }
                }
                Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(14.dp)) {
                    Column {
                        Text(t("อัสนี", "Asanee"), Modifier.semantics { heading() }, style = type(34, Bold, 1.3f))
                        Text(t("แบ่ง bitcoin เป็นกระเป๋า ตามเรื่องที่อยากเก็บ", "Split your bitcoin into pockets for the things you save for"), color = Palette.Dim, style = type(17))
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        fun choose(service: Backend) = app.edit<Screen.Start> { it.copy(service = service) }
                        Service(Glyph.Server, "LNbits", t("ล็อกอินบัญชีบนเซิร์ฟเวอร์ LNbits", "Log in to your account on an LNbits server"), screen.service == Backend.LNBITS) { choose(Backend.LNBITS) }
                        Service(Glyph.Link, "Nostr Wallet Connect", if (NWC_ON) t("สแกน QR หรือวางลิงก์จากกระเป๋าอื่น", "Scan a QR or paste a link from another wallet") else t("ยังไม่เปิดให้ใช้", "Not available yet"), screen.service == Backend.NWC, NWC_ON) { choose(Backend.NWC) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Glyph.Info, 22, Palette.Dim, 2f)
                        Text(t("เงินอยู่ที่บริการที่คุณเชื่อม ไม่ได้อยู่ในแอปนี้ ถ้าลบแอป เงินยังอยู่ที่เดิม", "Your money stays with the service you connect, not in this app. If you delete the app, the money is still there."), color = Palette.Dim, style = type(15))
                    }
                }
            }
            Footer {
                AppButton(t("ต่อไป", "Next")) { app.push(if (screen.service == Backend.LNBITS) Screen.Server() else Screen.Nwc()) }
            }
        }
        if (app.canGoBack) {
            val top = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
            Box(Modifier.widthIn(max = PageWidth).fillMaxWidth().padding(start = 8.dp, top = top)) {
                IconButton(Glyph.Prev, t("กลับ", "Back"), size = 26, modifier = Modifier.background(Palette.Page.copy(alpha = 0.6f), CircleShape), onClick = app::back)
            }
        }
    }
}

@Composable
private fun Service(glyph: Glyph, name: String, text: String, on: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val edge = if (on) Palette.Accent else Palette.Edge
    val ink = if (enabled) Palette.Text else Palette.Dim
    Row(
        Modifier.fillMaxWidth().selectableTap(rounded(22), on, enabled, onClick).background(Palette.Card).border(1.5.dp, edge, rounded(22))
            .heightIn(min = 80.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        Arrangement.spacedBy(14.dp),
        Alignment.CenterVertically,
    ) {
        Icon(glyph, 28, ink)
        Column(Modifier.weight(1f)) {
            Text(name, color = ink, style = type(17, Bold, 1.4f))
            Text(text, color = Palette.Dim, style = type(14, line = 1.4f))
        }
        if (enabled) Box(Modifier.size(22.dp).border(2.dp, edge, CircleShape), Alignment.Center) {
            if (on) Box(Modifier.size(12.dp).background(Palette.Accent, CircleShape))
        }
    }
}
