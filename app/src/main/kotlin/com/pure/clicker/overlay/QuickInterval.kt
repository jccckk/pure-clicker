package com.pure.clicker.overlay

/** A mixed scheme has no single initial value, even when a session default exists. */
internal class QuickInterval(intervals: List<Long>, defaultMs: Long) {
    val mixed = intervals.size > 1
    val initialMs = if (mixed) null else intervals.firstOrNull() ?: defaultMs
    val range = if (mixed) "${intervals.min()}–${intervals.max()}" else ""

    fun shouldApply(text: String, overrideAll: Boolean): Boolean =
        if (mixed) overrideAll else text.trim().toLongOrNull() != initialMs
}
