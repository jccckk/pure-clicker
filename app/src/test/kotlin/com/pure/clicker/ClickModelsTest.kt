package com.pure.clicker

import com.pure.clicker.engine.GestureEngine
import com.pure.clicker.model.ActionType
import com.pure.clicker.model.ClickAction
import com.pure.clicker.model.ClickTask
import com.pure.clicker.model.GlobalSettings
import com.pure.clicker.model.Point2D
import com.pure.clicker.overlay.OverlayController
import com.pure.clicker.util.InputBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClickModelsTest {
    @Test
    fun deepCopyIsolatesMutableMultiPoints() {
        val original = ClickTask(
            name = "Test",
            loopCount = 5,
            actions = mutableListOf(
                ClickAction(
                    type = ActionType.MULTI_TOUCH,
                    multiPoints = mutableListOf(Point2D(100f, 200f), Point2D(300f, 400f))
                )
            )
        )
        val copied = original.deepCopy(newId = true, newName = "Copy")
        copied.actions[0].multiPoints[0].x = 999f
        assertEquals(100f, original.actions[0].multiPoints[0].x, 0.01f)
        assertNotEquals(original.id, copied.id)
        assertEquals("Copy", copied.name)
    }

    @Test
    fun allEightActionTypesClassifiedProperly() {
        assertEquals(8, ActionType.entries.size)
        assertFalse(ActionType.GLOBAL_BACK.needsMarker)
        assertFalse(ActionType.GLOBAL_HOME.needsMarker)
        assertTrue(ActionType.SINGLE_CLICK.needsMarker)
        assertTrue(ActionType.SWIPE.needsMarker)
        assertTrue(ActionType.AREA_CLICK.needsMarker)
        assertTrue(ActionType.MULTI_TOUCH.needsMarker)
    }

    @Test
    fun globalSettingsShizukuDefaultDisabled() {
        val defaults = GlobalSettings()
        assertFalse(defaults.useShizukuElevation)
        assertTrue(defaults.autoCollapseOnLandscape)
        assertTrue(defaults.volumeDownLongPressStop)
        defaults.useShizukuElevation = true
        defaults.autoCollapseOnLandscape = false
        defaults.volumeDownLongPressStop = false
        assertTrue(defaults.useShizukuElevation)
        assertFalse(defaults.autoCollapseOnLandscape)
        assertFalse(defaults.volumeDownLongPressStop)
    }

    @Test
    fun scaledToProportionallyMapsCoordinatesAcrossResolutions() {
        val task = ClickTask(
            name = "1080p",
            refWidth = 1000,
            refHeight = 2000,
            actions = mutableListOf(
                ClickAction(type = ActionType.SINGLE_CLICK, x = 500f, y = 1000f),
                ClickAction(type = ActionType.SWIPE, x = 200f, y = 400f, endX = 800f, endY = 1600f),
                ClickAction(type = ActionType.MULTI_TOUCH, multiPoints = mutableListOf(Point2D(250f, 500f), Point2D(750f, 1500f)))
            )
        )
        val scaled = task.scaledTo(1500, 3000)
        assertEquals(1500, scaled.refWidth)
        assertEquals(3000, scaled.refHeight)
        assertEquals(750f, scaled.actions[0].x, 0.01f)
        assertEquals(1500f, scaled.actions[0].y, 0.01f)
        assertEquals(300f, scaled.actions[1].x, 0.01f)
        assertEquals(1200f, scaled.actions[1].endX, 0.01f)
        assertEquals(2400f, scaled.actions[1].endY, 0.01f)
        assertEquals(375f, scaled.actions[2].multiPoints[0].x, 0.01f)
        assertEquals(2250f, scaled.actions[2].multiPoints[1].y, 0.01f)
        // Original stays unmodified
        assertEquals(500f, task.actions[0].x, 0.01f)
    }

    @Test
    fun validateTaskBoundsDetectsOutOfRangeCoordinates() {
        val okTask = ClickTask(
            name = "Valid",
            actions = mutableListOf(
                ClickAction(type = ActionType.SINGLE_CLICK, x = 800f, y = 450f),
                ClickAction(type = ActionType.SWIPE, x = 100f, y = 200f, endX = 1500f, endY = 800f),
                ClickAction(type = ActionType.GLOBAL_BACK)
            )
        )
        assertNull(GestureEngine.validateTaskBounds(okTask, 1600, 900))

        val badClick = ClickTask(
            name = "OutOfBoundsClick",
            actions = mutableListOf(
                ClickAction(type = ActionType.SINGLE_CLICK, x = 99999f, y = 495f)
            )
        )
        val err1 = GestureEngine.validateTaskBounds(badClick, 1600, 900)
        assertNotNull(err1)
        assertTrue(err1!!.contains("第 1 步") && err1.contains("99999"))

        val badSwipeEnd = ClickTask(
            name = "OutOfBoundsSwipe",
            actions = mutableListOf(
                ClickAction(type = ActionType.SINGLE_CLICK, x = 200f, y = 200f),
                ClickAction(type = ActionType.SWIPE, x = 200f, y = 200f, endX = 200f, endY = 1200f)
            )
        )
        val err2 = GestureEngine.validateTaskBounds(badSwipeEnd, 1600, 900)
        assertNotNull(err2)
        assertTrue(err2!!.contains("第 2 步") && err2.contains("终点"))
    }

    @Test
    fun inputBoundsPreventsLoopCountOverflowIntoZero() {
        val huge = InputBounds.parseClampedInt("9999999999", 0, InputBounds.MAX_LOOP_COUNT, 0)
        assertTrue(huge.overflowed)
        assertFalse(huge.invalid)
        assertEquals(InputBounds.MAX_LOOP_COUNT, huge.value)
        assertNotEquals(0, huge.value)

        val zero = InputBounds.parseClampedInt("0", 0, InputBounds.MAX_LOOP_COUNT, 5)
        assertFalse(zero.overflowed)
        assertFalse(zero.invalid)
        assertEquals(0, zero.value)

        val blank = InputBounds.parseClampedInt("   ", 0, InputBounds.MAX_LOOP_COUNT, 3)
        assertTrue(blank.invalid)
        assertEquals(3, blank.value)

        val hugeLong = InputBounds.parseClampedLong("999999999999999999999", 10L, InputBounds.MAX_INTERVAL_MS, 100L)
        assertTrue(hugeLong.overflowed)
        assertEquals(InputBounds.MAX_INTERVAL_MS, hugeLong.value)
    }

    @Test
    fun deepCopySameIdPreservesUpdatedAtTimestampAndMaxRunDefaultZero() {
        val task = ClickTask(name = "Sync", updatedAtMillis = 123456789L)
        val sameCopy = task.deepCopy(newId = false)
        assertEquals(123456789L, sameCopy.updatedAtMillis)
        val defaults = GlobalSettings()
        assertEquals(0, defaults.maxRunSeconds)
        assertEquals(44, defaults.markerSizeDp)
    }

    @Test
    fun validateActionBoundsCatchesRotatedOutOfBoundsStep() {
        val landscapeClick = ClickAction(type = ActionType.SINGLE_CLICK, x = 1200f, y = 450f)
        assertNull(GestureEngine.validateActionBounds(landscapeClick, 1, 1600, 900))
        val portraitErr = GestureEngine.validateActionBounds(landscapeClick, 1, 900, 1600)
        assertNotNull(portraitErr)
        assertTrue(portraitErr!!.contains("1200"))
    }

    @Test
    fun sidebarLayoutFitsLandscapeHorizontalAndPortraitVerticalWithConcentricCorners() {
        assertTrue(OverlayController.isCompactHeightDp(424.9f))
        assertTrue(OverlayController.isCompactHeightDp(360f))
        assertFalse(OverlayController.isCompactHeightDp(600f))

        val horiz = OverlayController.sidebarSpec(horizontal = true)
        val compactVert = OverlayController.sidebarSpec(horizontal = false, compactVertical = true)
        val portraitVert = OverlayController.sidebarSpec(horizontal = false, compactVertical = false)

        // Exact Apple concentricity across all 3 modes: outer radius == inner squircle radius + rail padding
        assertEquals(horiz.innerCornerDp + horiz.railPadDp, horiz.outerCornerDp, 0.01f)
        assertEquals(compactVert.innerCornerDp + compactVert.railPadDp, compactVert.outerCornerDp, 0.01f)
        assertEquals(portraitVert.innerCornerDp + portraitVert.railPadDp, portraitVert.outerCornerDp, 0.01f)

        // Horizontal landscape bar (8 tools): slim 56dp height, ~99dp collapsed, ~468dp expanded (~514dp paused)
        assertEquals(56, horiz.estimatedHeightDp(collapsed = false, paused = false))
        assertEquals(56, horiz.estimatedHeightDp(collapsed = true, paused = false))
        val horizCollapsedW = horiz.estimatedWidthDp(collapsed = true, paused = false)
        val horizExpandedW = horiz.estimatedWidthDp(collapsed = false, paused = false)
        val horizPausedW = horiz.estimatedWidthDp(collapsed = false, paused = true)
        assertTrue("horizCollapsedW=$horizCollapsedW should be <= 110dp", horizCollapsedW <= 110)
        assertTrue("horizExpandedW=$horizExpandedW should fit 640dp landscape width", horizExpandedW <= 480)
        assertTrue("horizPausedW=$horizPausedW should fit 640dp landscape width", horizPausedW <= 530)

        // Compact vertical fallback & normal portrait rail (8 tools)
        assertTrue(compactVert.estimatedHeightDp(collapsed = false, paused = false) <= 360)
        assertTrue(portraitVert.estimatedHeightDp(collapsed = false, paused = false) <= 480)
    }

    @Test
    fun blankDraftDiscardsWhenEmptyAndAutoSavesOnceKeysAdded() {
        assertTrue(OverlayController.shouldDiscardBlankDraft(startedAsBlankDraft = true, actionCount = 0))
        assertFalse(OverlayController.shouldDiscardBlankDraft(startedAsBlankDraft = true, actionCount = 1))
        assertFalse(OverlayController.shouldDiscardBlankDraft(startedAsBlankDraft = true, actionCount = 5))
        // Existing saved schemes cleared to 0 keys should NOT be auto-deleted
        assertFalse(OverlayController.shouldDiscardBlankDraft(startedAsBlankDraft = false, actionCount = 0))
    }
}
