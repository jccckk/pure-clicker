package com.pure.clicker

import com.pure.clicker.engine.GestureEngine
import com.pure.clicker.model.ActionType
import com.pure.clicker.model.ClickAction
import com.pure.clicker.model.ClickTask
import com.pure.clicker.model.GlobalSettings
import com.pure.clicker.model.Point2D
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
        defaults.useShizukuElevation = true
        defaults.autoCollapseOnLandscape = false
        assertTrue(defaults.useShizukuElevation)
        assertFalse(defaults.autoCollapseOnLandscape)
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
}
