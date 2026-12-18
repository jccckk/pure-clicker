package com.pure.clicker.util

import java.math.BigInteger

data class ParsedInt(
    val value: Int,
    val overflowed: Boolean,
    val invalid: Boolean
)

data class ParsedLong(
    val value: Long,
    val overflowed: Boolean,
    val invalid: Boolean
)

/**
 * Overflow-safe numeric input helpers using BigInteger so huge strings like "9999999999"
 * are explicitly flagged as overflow instead of silently falling back to 0 (infinite loop).
 */
object InputBounds {
    const val MAX_LOOP_COUNT = 999_999
    const val MAX_REPEAT_COUNT = 999_999
    const val MIN_INTERVAL_MS = 10L
    const val MAX_INTERVAL_MS = 3_600_000L
    const val MIN_PRESS_MS = 10L
    const val MAX_PRESS_MS = 60_000L
    const val MIN_LONG_PRESS_MS = 200L
    const val MAX_LONG_PRESS_MS = 60_000L
    const val MIN_SWIPE_MS = 50L
    const val MAX_SWIPE_MS = 10_000L
    const val MIN_AREA_PX = 60
    const val MAX_AREA_PX = 1_000
    const val MIN_OFFSET_PX = 0
    const val MAX_OFFSET_PX = 100
    const val MIN_RANDOM_DELAY_MS = 0
    const val MAX_RANDOM_DELAY_MS = 1_000
    const val MAX_DELAY_MS = 3_600_000L
    const val MAX_RUN_SECONDS = 86_400

    fun pressRangeFor(type: com.pure.clicker.model.ActionType): Pair<Long, Long> = when (type) {
        com.pure.clicker.model.ActionType.LONG_PRESS -> MIN_LONG_PRESS_MS to MAX_LONG_PRESS_MS
        com.pure.clicker.model.ActionType.SWIPE -> MIN_SWIPE_MS to MAX_SWIPE_MS
        else -> MIN_PRESS_MS to MAX_PRESS_MS
    }

    fun parseClampedInt(raw: String, min: Int, max: Int, fallback: Int): ParsedInt {
        val s = raw.trim()
        if (s.isEmpty()) return ParsedInt(fallback, overflowed = false, invalid = true)
        val bi = try {
            BigInteger(s)
        } catch (_: NumberFormatException) {
            return ParsedInt(fallback, overflowed = false, invalid = true)
        }
        val minBi = BigInteger.valueOf(min.toLong())
        val maxBi = BigInteger.valueOf(max.toLong())
        return when {
            bi > maxBi -> ParsedInt(max, overflowed = true, invalid = false)
            bi < minBi -> ParsedInt(min, overflowed = true, invalid = false)
            else -> ParsedInt(bi.toInt(), overflowed = false, invalid = false)
        }
    }

    fun parseClampedLong(raw: String, min: Long, max: Long, fallback: Long): ParsedLong {
        val s = raw.trim()
        if (s.isEmpty()) return ParsedLong(fallback, overflowed = false, invalid = true)
        val bi = try {
            BigInteger(s)
        } catch (_: NumberFormatException) {
            return ParsedLong(fallback, overflowed = false, invalid = true)
        }
        val minBi = BigInteger.valueOf(min)
        val maxBi = BigInteger.valueOf(max)
        return when {
            bi > maxBi -> ParsedLong(max, overflowed = true, invalid = false)
            bi < minBi -> ParsedLong(min, overflowed = true, invalid = false)
            else -> ParsedLong(bi.toLong(), overflowed = false, invalid = false)
        }
    }
}
