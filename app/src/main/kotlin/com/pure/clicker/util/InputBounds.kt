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
    const val MAX_DELAY_MS = 3_600_000L
    const val MAX_RUN_SECONDS = 86_400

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
