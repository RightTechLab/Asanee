package com.asanee.app

import kotlin.time.Clock
import kotlin.time.ExperimentalTime

@OptIn(ExperimentalTime::class)
fun nowSeconds(): Long = Clock.System.now().epochSeconds

/** A moment on Bangkok's clock, the months the core groups history by. */
class BangkokTime(epochSeconds: Long) {
    private val seconds = epochSeconds + 7 * 3600
    val epochDay = seconds.floorDiv(86_400L)
    val year: Int
    val month: Int
    val day: Int

    init {
        // Civil date from days since 1970-01-01 (Howard Hinnant).
        val z = epochDay + 719_468
        val era = z.floorDiv(146_097L)
        val doe = z - era * 146_097
        val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        day = (doy - (153 * mp + 2) / 5 + 1).toInt()
        month = (if (mp < 10) mp + 3 else mp - 9).toInt()
        year = (yoe + era * 400 + if (month <= 2) 1 else 0).toInt()
    }

    val time: String
        get() {
            val rest = seconds.mod(86_400L)
            fun two(n: Long) = n.toString().padStart(2, '0')
            return "${two(rest / 3600)}:${two(rest % 3600 / 60)}" + t(" น.", "")
        }

    fun dayLabel(now: Long): String {
        val today = BangkokTime(now)
        return when (today.epochDay - epochDay) {
            0L -> t("วันนี้", "Today")
            1L -> t("เมื่อวาน", "Yesterday")
            else -> "$day ${MONTHS[month - 1].second.text}" + if (year == today.year) "" else " ${yearName(year)}"
        }
    }
}

/** The time alone today, with the day in front otherwise. */
fun timeLabel(at: Long, now: Long): String {
    val t = BangkokTime(at)
    return if (t.epochDay == BangkokTime(now).epochDay) t.time else "${t.dayLabel(now)} ${t.time}"
}

private val MONTHS = listOf(
    Words("มกราคม", "January") to Words("ม.ค.", "Jan"),
    Words("กุมภาพันธ์", "February") to Words("ก.พ.", "Feb"),
    Words("มีนาคม", "March") to Words("มี.ค.", "Mar"),
    Words("เมษายน", "April") to Words("เม.ย.", "Apr"),
    Words("พฤษภาคม", "May") to Words("พ.ค.", "May"),
    Words("มิถุนายน", "June") to Words("มิ.ย.", "Jun"),
    Words("กรกฎาคม", "July") to Words("ก.ค.", "Jul"),
    Words("สิงหาคม", "August") to Words("ส.ค.", "Aug"),
    Words("กันยายน", "September") to Words("ก.ย.", "Sep"),
    Words("ตุลาคม", "October") to Words("ต.ค.", "Oct"),
    Words("พฤศจิกายน", "November") to Words("พ.ย.", "Nov"),
    Words("ธันวาคม", "December") to Words("ธ.ค.", "Dec"),
)

fun monthTitle(year: Int, month: Int) = "${MONTHS[month - 1].first.text} ${yearName(year)}"

/** Thai counts years from the Buddha. */
private fun yearName(year: Int) = t("${year + 543}", "$year")
