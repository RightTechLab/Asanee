package com.asanee.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

private val CORNERS by lazy {
    PathParser().parsePathString("M4 50V24A20 20 0 0 1 24 4H50M170 4H196A20 20 0 0 1 216 24V50M216 170V196A20 20 0 0 1 196 216H170M50 216H24A20 20 0 0 1 4 196V170").toPath()
}

/** The camera inside the design's corners, or why there is no picture. Whatever is typed or pasted elsewhere still works. */
@Composable
fun ScanFrame(platform: Platform, hint: String, modifier: Modifier, onText: (String) -> Unit) {
    var problem by remember { mutableStateOf<CameraProblem?>(null) }
    Box(modifier.clip(rounded(28)).background(Palette.Card), Alignment.Center) {
        when (problem) {
            null -> {
                platform.Camera(Modifier.fillMaxSize(), onText) { problem = it }
                Canvas(Modifier.size(220.dp).offset(y = (-9).dp).semantics { contentDescription = t("กล้องสแกน QR", "QR scanner") }) {
                    scale(size.width / 220f, Offset.Zero) {
                        drawPath(CORNERS, Palette.Text, style = Stroke(5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
                Text(
                    hint, Modifier.align(Alignment.BottomCenter).padding(start = 10.dp, end = 10.dp, bottom = 18.dp).background(Palette.Card.copy(alpha = 0.8f), rounded(12)).padding(horizontal = 8.dp),
                    color = Palette.Text, style = type(15), textAlign = TextAlign.Center,
                )
            }
            else -> Column(Modifier.padding(24.dp).announced(), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
                val denied = problem == CameraProblem.Denied
                Icon(Glyph.Scan, 40, Palette.Dim)
                Text(
                    if (denied) t("อัสนียังใช้กล้องไม่ได้ เปิดสิทธิ์กล้องในตั้งค่าเครื่อง หรือวางข้อมูลแทนได้", "Asanee can't use the camera. Allow it in your phone's settings, or paste instead.") else t("เปิดกล้องในเครื่องนี้ไม่ได้ วางข้อมูลแทนได้", "The camera won't open on this phone. You can paste instead."),
                    color = Palette.Dim, textAlign = TextAlign.Center,
                )
                if (denied) AppButton(t("เปิดตั้งค่าเครื่อง", "Open settings"), Modifier.widthIn(min = 180.dp), ButtonKind.Outline, height = 48, size = 15, onClick = platform::openAppSettings)
            }
        }
    }
}

@Composable
fun FingerButton(label: String, size: Int, glyphSize: Int, onClick: () -> Unit) {
    Box(
        Modifier.size(size.dp).tap(CircleShape, onClick = onClick).background(Palette.Accent).semantics { contentDescription = label },
        Alignment.Center,
    ) { Icon(Glyph.Finger, glyphSize, Palette.Ink) }
}
