package com.pure.clicker

import com.pure.clicker.ui.AppleMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppleMotionTest {

    @Test
    fun timingTokensMatchAppleEfficiencyRanges() {
        assertTrue(
            "Micro duration must be in 150..220ms",
            AppleMotion.DURATION_MICRO_MS in 150L..220L
        )
        assertTrue(
            "Tab duration must be in 150..220ms",
            AppleMotion.DURATION_TAB_MS in 150L..220L
        )
        assertTrue(
            "List reflow duration must be in 150..220ms",
            AppleMotion.DURATION_LIST_REFLOW_MS in 150L..220L
        )
        assertTrue(
            "Modal enter duration must be in 280..380ms",
            AppleMotion.DURATION_MODAL_ENTER_MS in 280L..380L
        )
        assertTrue(
            "Page transition duration must be in 280..380ms",
            AppleMotion.DURATION_PAGE_MS in 280L..380L
        )
    }

    @Test
    fun tactileScaleAndSpringParametersStayWithinSpec() {
        assertTrue(AppleMotion.MIN_PRESSED_SCALE in 0.96f..0.98f)
        assertTrue(AppleMotion.DEFAULT_PRESSED_SCALE in 0.96f..0.98f)
        assertTrue(AppleMotion.MODAL_BACKDROP_SCALE in 0.94f..0.965f)
        assertTrue(AppleMotion.SPRING_STIFFNESS in 380f..450f)
        assertTrue(AppleMotion.SPRING_DAMPING in 32f..38f)
        assertEquals(0.8f, AppleMotion.SPRING_MASS, 0.001f)
    }

    @Test
    fun springCurveStartsCrispAndSettlesWithoutExcessWobble() {
        assertEquals(0f, AppleMotion.evaluateSpring(0f), 0.0001f)
        assertEquals(1f, AppleMotion.evaluateSpring(1f), 0.0001f)
        assertEquals(0f, AppleMotion.evaluateSpring(-0.2f), 0.0001f)
        assertEquals(1f, AppleMotion.evaluateSpring(1.5f), 0.0001f)

        // Crisp initial response: by 30% of the duration, spring has already covered >55% of distance
        val at30 = AppleMotion.evaluateSpring(0.30f)
        assertTrue("Expected crisp start at t=0.30, got $at30", at30 > 0.55f)

        // Critically-near-damped: maximum overshoot stays under 3% (no rubbery bounce/wobble)
        var maxVal = 0f
        var minAfterHalf = Float.MAX_VALUE
        for (i in 1..100) {
            val f = i / 100f
            val v = AppleMotion.evaluateSpring(f)
            assertTrue("Spring value must be finite at f=$f", v.isFinite())
            if (v > maxVal) maxVal = v
            if (f >= 0.5f && v < minAfterHalf) minAfterHalf = v
        }
        assertTrue("Expected max overshoot < 1.03, got $maxVal", maxVal < 1.03f)
        assertTrue("Expected high settle by midpoint, got min=$minAfterHalf", minAfterHalf > 0.80f)
    }

    @Test
    fun springCurveHandlesUnderCriticalAndOverDampedRegimes() {
        // Under-damped
        val underMid = AppleMotion.evaluateSpring(0.5f, stiffness = 400f, damping = 18f, mass = 0.8f)
        assertTrue(underMid.isFinite() && underMid > 0.5f)
        // Critically-damped (c = 2 * sqrt(k * m) = 2 * sqrt(320) ~= 35.777)
        val critMid = AppleMotion.evaluateSpring(0.5f, stiffness = 400f, damping = 35.777f, mass = 0.8f)
        assertTrue(critMid.isFinite() && critMid in 0.7f..1.01f)
        // Over-damped
        val overMid = AppleMotion.evaluateSpring(0.5f, stiffness = 400f, damping = 55f, mass = 0.8f)
        assertTrue(overMid.isFinite() && overMid in 0.5f..1.0f)
    }
}
