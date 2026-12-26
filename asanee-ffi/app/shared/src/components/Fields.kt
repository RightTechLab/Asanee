package com.asanee.app

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

/**
 * What people type here is addresses, codes and tokens: nothing a keyboard should capitalise or correct. `Password` is
 * for whatever can spend money, even when it stays readable: it keeps the keyboard from learning it.
 */
fun plainKeyboard(type: KeyboardType = KeyboardType.Ascii) =
    KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = type)

@Composable
fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    edge: Color = Palette.Edge,
    keyboard: KeyboardOptions = plainKeyboard(),
    transform: VisualTransformation = VisualTransformation.None,
    lines: Int = 1,
    height: Int = if (lines > 1) 128 else 56,
    style: TextStyle = type(17),
    end: (@Composable () -> Unit)? = null,
) {
    var focused by remember { mutableStateOf(false) }
    BasicTextField(
        value, onChange,
        modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.semantics { contentDescription = label },
        textStyle = style,
        keyboardOptions = keyboard,
        singleLine = lines == 1,
        minLines = lines,
        maxLines = maxOf(lines, 1),
        visualTransformation = transform,
        cursorBrush = SolidColor(Palette.Accent),
    ) { input ->
        Row(
            Modifier.background(Palette.Card, rounded(16))
                .border(if (focused) 3.dp else 1.5.dp, if (focused && edge == Palette.Edge) Palette.Glow else edge, rounded(16))
                .heightIn(min = height.dp)
                .padding(start = 16.dp, end = if (end == null) 16.dp else 4.dp, top = if (lines > 1) 14.dp else 0.dp, bottom = if (lines > 1) 14.dp else 0.dp),
            Arrangement.spacedBy(8.dp),
            if (lines > 1) Alignment.Top else Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f), if (lines > 1) Alignment.TopStart else Alignment.CenterStart) {
                if (value.isEmpty()) Text(placeholder, Modifier.fillMaxWidth(), style = style, color = Palette.Dim, textAlign = style.textAlign)
                input()
            }
            end?.invoke()
        }
    }
}

/** A field under its name, with a line of help or an error below. */
@Composable
fun Labelled(label: String, below: (@Composable () -> Unit)? = null, field: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
        Text(label, style = type(16, Bold))
        field()
        below?.invoke()
    }
}

@Composable
fun FieldError(text: String?, glyph: Glyph = Glyph.Cross) {
    if (text != null) Note(glyph, text, Palette.Bad, modifier = Modifier.announced(urgent = true))
}

@Composable
fun Suffix(text: String) = Text(text, Modifier.padding(end = 12.dp), color = Palette.Dim)
