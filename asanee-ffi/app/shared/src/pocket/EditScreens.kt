package com.asanee.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.asanee.ffi.Pocket
import kotlinx.coroutines.delay

/** The first step: what the pocket is for. */
@Composable
fun EditScreen(app: AppState, screen: Screen.Edit) {
    val money = app.money
    val isNew = screen.id == null
    LaunchedEffect(screen.address, screen.check) {
        if (screen.check != NameCheck.Busy) return@LaunchedEffect
        delay(600)
        app.checkAddress(screen.address)
    }
    fun change(edit: (Screen.Edit) -> Screen.Edit) = app.edit(edit)
    Page(if (isNew) t("สร้างกระเป๋า", "New pocket") else t("แก้กระเป๋า", "Edit pocket"), app::back, 22, frozen = app.work == Work.SavePocket || app.work == Work.DeletePocket, footer = {
        if (isNew) AppButton(t("ต่อไป", "Next"), enabled = screen.valid) { change { it.copy(dressing = true) } }
        else WorkButton(app, t("บันทึก", "Save"), t("กำลังบันทึก…", "Saving…"), app.work == Work.SavePocket, screen.valid, onClick = app::savePocket)
    }) {
        if (isNew) StepMark(1)
        Labelled(t("ชื่อกระเป๋า", "Pocket name")) {
            Field(t("ชื่อกระเป๋า", "Pocket name"), screen.name, { typed -> change { it.copy(name = typed.take(20)) } }, placeholder = t("เช่น เก็บเที่ยว", "Like Trip"), keyboard = KeyboardOptions.Default)
        }
        val domain = app.snapshot?.addressDomain
        if (domain != null) Labelled("Lightning address", { AddressLine(app, screen) }) {
            Field("Lightning address", screen.address, app::typeAddress, placeholder = "trip", edge = when (screen.check) {
                NameCheck.Free -> Palette.Good
                NameCheck.Taken, NameCheck.Invalid -> Palette.Bad
                else -> Palette.Edge
            }) { Suffix("@$domain") }
        }
        val goal = screen.goal.toLongOrNull() ?: 0
        val hint = if (goal > 0) Money(app.thbPerBtc, bahtFirst = false, hidden = false).other(goal) else t("ไม่ตั้งก็ได้", "Optional")
        Labelled(t("เป้าหมาย", "Goal"), { if (hint != null) Text(hint, color = Palette.Dim, style = type(14)) }) {
            Field(
                t("เป้าหมาย", "Goal"), screen.goal, { typed -> change { it.copy(goal = typed.filter { c -> c in '0'..'9' }.trimStart('0').take(9)) } },
                placeholder = "0", keyboard = plainKeyboard(KeyboardType.Number),
            ) { Suffix("sats") }
        }
        if (!isNew) {
            DressRow(screen.draft(app)) { change { if (it.valid) it.copy(dressing = true) else it } }
            WorkButton(app, t("ลบกระเป๋า", "Delete pocket"), t("กำลังลบ…", "Deleting…"), app.work == Work.DeletePocket, kind = ButtonKind.DangerOutline, glyph = Glyph.Bin, onClick = app::askDelete)
        }
    }
}

/** The pocket as it would look if saved now. */
private fun Screen.Edit.draft(app: AppState) =
    Pocket("", name.ifBlank { t("ชื่อกระเป๋า", "Pocket name") }, id?.let { app.pocket(it).balance } ?: 0, goal.toLongOrNull() ?: 0, icon, color.toUInt(), null)

@Composable
private fun AddressLine(app: AppState, screen: Screen.Edit) {
    val (glyph, color, text) = when (screen.check) {
        NameCheck.None -> Triple(null, Palette.Dim, t("ยังไม่ตั้งก็ได้ ตั้งทีหลังได้เสมอ", "Optional. You can set it later."))
        NameCheck.Busy -> Triple(Glyph.Clock, Palette.Dim, t("กำลังเช็กชื่อ…", "Checking the name…"))
        NameCheck.Free -> Triple(Glyph.Okay, Palette.Good, t("ใช้ชื่อนี้ได้", "This name is free"))
        NameCheck.Taken -> Triple(Glyph.Cross, Palette.Bad, t("มีคนใช้แล้ว ลอง ${screen.address}${BangkokTime(app.now()).year}", "Taken. Try ${screen.address}${BangkokTime(app.now()).year}"))
        NameCheck.Invalid -> Triple(Glyph.Cross, Palette.Bad, t("ใช้ a-z ตัวเลข จุด หรือขีด อย่างน้อย 2 ตัว", "Use a-z, numbers, dots or dashes, at least 2"))
        NameCheck.Unknown -> Triple(Glyph.Info, Palette.Dim, t("เช็กชื่อไม่ได้ตอนนี้ จะเช็กอีกครั้งตอนบันทึก", "Can't check the name now. We'll check when you save."))
    }
    Row(Modifier.announced(), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        if (glyph != null) Icon(glyph, 18, color, 2f)
        Text(text, color = color, style = type(14))
    }
}

@Composable
private fun DressRow(pocket: Pocket, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().tap(rounded(20), onClick = onClick).background(Palette.Card).heightIn(min = 72.dp).padding(12.dp, 8.dp, 16.dp, 8.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Tile(pocket.glyph, pocket.fill, 48.dp, 15, 26)
        Column(Modifier.weight(1f)) {
            Text(t("แต่งกระเป๋า", "Style your pocket"), style = type(16, Bold))
            Text(t("เปลี่ยนไอคอนและสี", "Change icon and colour"), color = Palette.Dim, style = type(14, line = 1.4f))
        }
        Icon(Glyph.Next, 20, Palette.Dim, 2f)
    }
}

/** The second step: how the pocket looks. */
@Composable
fun DressScreen(app: AppState, screen: Screen.Edit) {
    val isNew = screen.id == null
    Page(t("แต่งกระเป๋า", "Style your pocket"), app::back, 24, frozen = app.work == Work.SavePocket, pinned = {
        Column(Modifier.fillMaxWidth().padding(16.dp, 10.dp, 16.dp, 22.dp), Arrangement.spacedBy(22.dp), Alignment.CenterHorizontally) {
            if (isNew) StepMark(2)
            Box(Modifier.width(218.dp)) { PocketTile(screen.draft(app), app.money, Modifier.fillMaxWidth(), zoom = 1.2529f) }
        }
    }, footer = {
        WorkButton(
            app, if (isNew) t("สร้างกระเป๋า", "New pocket") else t("บันทึก", "Save"),
            if (isNew) t("กำลังสร้างกระเป๋า…", "Creating the pocket…") else t("กำลังบันทึก…", "Saving…"),
            app.work == Work.SavePocket, screen.valid, onClick = app::savePocket,
        )
    }) {
        Choices(t("ไอคอน", "Icon"), POCKET_ICONS.entries.toList(), 6, 8) { (key, icon), modifier ->
            val on = screen.icon == key
            Box(
                modifier.selectableTap(rounded(16), on) { app.edit<Screen.Edit> { it.copy(icon = key) } }
                    .background(if (on) Palette.Text else Palette.Card).heightIn(min = 52.dp).semantics { contentDescription = icon.second.text },
                Alignment.Center,
            ) { Icon(icon.first, 26, if (on) Palette.Page else Palette.Text) }
        }
        Choices(t("สี", "Colour"), POCKET_COLORS.withIndex().toList(), 4, 11) { (index, color), modifier ->
            val on = screen.color == index
            Box(modifier.then(if (on) Modifier.ring() else Modifier)) {
                Row(
                    Modifier.fillMaxWidth().selectableTap(rounded(16), on) { app.edit<Screen.Edit> { it.copy(color = index) } }
                        .background(color.second).heightIn(min = 52.dp),
                    Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally),
                    Alignment.CenterVertically,
                ) {
                    if (on) Icon(Glyph.Tick, 16, Palette.Ink, 2f)
                    Text(color.first.text, color = Palette.Ink, style = type(13, Bold))
                }
            }
        }
    }
}

@Composable
private fun <T> Choices(label: String, items: List<T>, columns: Int, gap: Int, item: @Composable (T, Modifier) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = type(16, Bold))
        Column(verticalArrangement = Arrangement.spacedBy(gap.dp)) {
            items.chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(gap.dp)) { row.forEach { item(it, Modifier.weight(1f)) } }
            }
        }
    }
}
