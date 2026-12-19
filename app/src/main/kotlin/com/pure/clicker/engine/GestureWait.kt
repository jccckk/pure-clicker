package com.pure.clicker.engine

internal enum class WaitPhase {
    NONE, START_DELAY, STEP_DELAY_BEFORE, POST_GESTURE_INTERVAL;

    val dispatchDirectly: Boolean get() = this == STEP_DELAY_BEFORE
}

// The interval already includes jitter. Never roll it again when resuming.
internal data class PausedWait(val phase: WaitPhase = WaitPhase.NONE, val remainingMs: Long = 0L) {
    val resumeDelayMs: Long get() = if (phase == WaitPhase.NONE) 80L else remainingMs
}

internal fun snapshotWait(phase: WaitPhase, deadlineMs: Long, nowMs: Long): PausedWait =
    if (phase == WaitPhase.NONE) PausedWait()
    else PausedWait(phase, (deadlineMs - nowMs).coerceAtLeast(0L))

internal fun remainingRunMs(maxSeconds: Int, accumulatedMs: Long): Long =
    (maxSeconds * 1000L - accumulatedMs).coerceAtLeast(0L)
