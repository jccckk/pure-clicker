package com.pure.clicker

import com.pure.clicker.engine.GestureEngine
import com.pure.clicker.engine.WaitPhase
import com.pure.clicker.engine.remainingRunMs
import com.pure.clicker.engine.snapshotWait
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureWaitTest {
    @Test
    fun postGestureWaitKeepsJitterAndContinuesToNextStep() {
        val wait = snapshotWait(WaitPhase.POST_GESTURE_INTERVAL, 2604, 1400)
        assertEquals(1204L, wait.resumeDelayMs)
        assertFalse(wait.phase.dispatchDirectly)
    }

    @Test
    fun stepDelayResumesAtDispatchEvenIfDeadlinePassed() {
        val wait = snapshotWait(WaitPhase.STEP_DELAY_BEFORE, 3000, 2010)
        assertEquals(990L, wait.resumeDelayMs)
        assertTrue(wait.phase.dispatchDirectly)
        val due = snapshotWait(wait.phase, 3000, 3001)
        assertEquals(0L, due.resumeDelayMs)
        assertTrue(due.phase.dispatchDirectly)
    }

    @Test
    fun repeatedPausesSubtractOnlyTimeSpentRunning() {
        for (phase in WaitPhase.entries.filterNot { it == WaitPhase.NONE }) {
            val first = snapshotWait(phase, 2600, 1450)
            val second = snapshotWait(first.phase, 8000 + first.resumeDelayMs, 8300)
            val third = snapshotWait(second.phase, 15000 + second.resumeDelayMs, 15150)
            assertEquals(phase, third.phase)
            assertEquals(700L, third.resumeDelayMs)
        }
    }

    @Test
    fun onlyInFlightGesturesUseTransitionDelay() {
        val wait = snapshotWait(WaitPhase.NONE, 9000, 100)
        assertEquals(0L, wait.remainingMs)
        assertEquals(80L, wait.resumeDelayMs)
        assertFalse(wait.phase.dispatchDirectly)
    }

    @Test
    fun countdownAndResumeNeverExtendRunBudget() {
        val countdown = snapshotWait(WaitPhase.START_DELAY, 4000, 2500)
        assertEquals(1500L, countdown.resumeDelayMs)
        assertFalse(countdown.phase.dispatchDirectly)
        assertEquals(1000L, remainingRunMs(1, 0))
        assertEquals(15L, remainingRunMs(1, 985))
        assertEquals(0L, remainingRunMs(1, 1001))
    }

    @Test
    fun normalizedLastLoopDoesNotReplayOnResume() {
        val next = GestureEngine.normalizeCursorAtBoundary(1, 2, 0, true, 2, 2)
        assertEquals(2, next.currentLoop)
        assertEquals(0, next.stepIndex)
        assertFalse(next.completedAllLoops)
        val end = GestureEngine.normalizeCursorAtBoundary(next.currentLoop, 2, 0, true, 2, 2)
        assertTrue(end.completedAllLoops)
    }
}
