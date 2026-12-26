package com.asanee.app

import kotlin.math.abs
import kotlin.math.roundToLong

private const val SATS_PER_BTC = 100_000_000.0
const val HIDDEN = "•••••"

fun grouped(value: Long): String =
    (if (value < 0) "−" else "") + abs(value).toString().reversed().chunked(3).joinToString(",").reversed()

/** How amounts read right now. Without a rate there is no baht anywhere, not even as the main unit. */
class Money(private val thbPerBtc: Double?, bahtFirst: Boolean, val hidden: Boolean) {
    val hasBaht = thbPerBtc != null
    val baht = bahtFirst && hasBaht
    val unit = if (baht) t("บาท", "baht") else "sats"

    fun toBaht(sats: Long): Double = sats * thbPerBtc!! / SATS_PER_BTC
    fun fromBaht(baht: Double): Long = (baht / thbPerBtc!! * SATS_PER_BTC).roundToLong()

    /** Whole baht as in the design, but satang under one baht, so a small fee does not read as free. */
    private fun thb(sats: Long): String {
        val value = toBaht(sats)
        if (value == 0.0 || abs(value) >= 0.995) return grouped(value.roundToLong())
        return (if (value < 0) "−" else "") + "0." + (abs(value) * 100).roundToLong().toString().padStart(2, '0')
    }

    fun number(sats: Long) = if (baht) thb(sats) else grouped(sats)
    fun full(sats: Long) = "${number(sats)} $unit"

    /** The same amount in the other unit, or null when there is no rate. */
    fun other(sats: Long): String? = when {
        baht -> "${grouped(sats)} sats"
        hasBaht -> t("≈ ${thb(sats)} บาท", "≈ ${thb(sats)} baht")
        else -> null
    }

    fun balanceNumber(sats: Long) = if (hidden) HIDDEN else number(sats)
    fun balance(sats: Long) = if (hidden) HIDDEN else full(sats)
    fun balanceOther(sats: Long): String? = if (hidden && hasBaht) "•••" else other(sats)

    /** Sats in one baht, for the settings page. */
    val satsPerBaht: Long? = thbPerBtc?.let { (SATS_PER_BTC / it).roundToLong() }
}

/** What the keypad holds, in the unit on screen. `exact` keeps the sats of a shortcut that baht would round. */
data class Amount(val text: String = "", val exact: Long? = null) {
    val typed get() = text.toLongOrNull() ?: 0

    fun press(key: String) = Amount(if (key == DELETE) text.dropLast(1) else (text + key).trimStart('0').take(9))

    fun sats(money: Money): Long = exact ?: if (money.baht) money.fromBaht(typed.toDouble()) else typed

    companion object {
        const val DELETE = "del"

        fun of(sats: Long, money: Money) = Amount((if (money.baht) money.toBaht(sats).toLong() else sats).toString(), sats)
    }
}
