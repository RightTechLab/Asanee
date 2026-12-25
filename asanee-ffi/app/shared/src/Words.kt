package com.asanee.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.intl.Locale
import com.asanee.ffi.Language

/** Of the process, because a notification needs it with no screen open. Whatever is on screen follows a change at once. */
private var thai by mutableStateOf(true)

fun speak(language: Language) {
    thai = when (language) {
        Language.THAI -> true
        Language.ENGLISH -> false
        Language.SYSTEM -> Locale.current.language == "th"
    }
}

/** Both languages side by side, so that neither can be missing. */
fun t(th: String, en: String) = if (thai) th else en

/** Words kept in a list, which is built before anyone knows the language. */
class Words(private val th: String, private val en: String) {
    val text get() = t(th, en)
}

/** English counts: 1 pocket, 2 pockets. */
fun counted(n: Int, one: String) = if (n == 1) "1 $one" else "$n ${one}s"
