package com.pure.clicker

import com.pure.clicker.overlay.QuickInterval
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickIntervalTest {
    @Test
    fun mixedOverrideRequiresConsentAndDoesNotInheritSessionDefault() {
        val mixed = QuickInterval(listOf(1600, 100), 200)
        assertNull(mixed.initialMs)
        assertEquals("100–1600", mixed.range)
        assertFalse(mixed.shouldApply("", false))
        assertFalse(mixed.shouldApply("200", false))
        assertTrue(mixed.shouldApply("100", true))
    }

    @Test
    fun uniformUsesFinalValueAndBlankDraftUsesSessionDefault() {
        val uniform = QuickInterval(listOf(100), 200)
        assertTrue(uniform.shouldApply("200", false))
        assertFalse(uniform.shouldApply("100", false))
        assertFalse(uniform.shouldApply("00100", false))
        assertEquals(200L, QuickInterval(emptyList(), 200).initialMs)
    }
}
