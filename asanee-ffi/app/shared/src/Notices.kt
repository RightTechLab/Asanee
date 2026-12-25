package com.asanee.app

import com.asanee.ffi.AsaneeInterface
import com.asanee.ffi.Income

class Notice(val title: String, val text: String)

/**
 * Asks the network what came in since anything last looked, and puts it in words. Null when there is nothing to tell
 * or the user wants no notices. Amounts are left out for someone who hides them on opening the app.
 */
fun incomeNotice(core: AsaneeInterface): Notice? {
    val prefs = core.prefs()
    if (!prefs.notify) return null
    val found = core.lookForIncome()
    if (found.isEmpty()) return null
    speak(prefs.language)
    return wording(found, prefs.hideOnOpen)
}

fun wording(found: List<Income>, hidden: Boolean): Notice {
    val sats = "${grouped(found.sumOf { it.amount })} sats"
    val title = when {
        hidden -> t("เงินเข้า", "Money received")
        else -> t("เงินเข้า $sats", "Received $sats")
    }
    val pocket = found.first().pocket ?: t("เงินที่ยังไม่จัด", "Unsorted")
    return Notice(title, if (found.size == 1) t("เข้า$pocket", "Into $pocket") else t("${found.size} รายการ", counted(found.size, "payment")))
}
