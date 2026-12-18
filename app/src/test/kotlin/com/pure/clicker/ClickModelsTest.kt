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

    @Test
    fun computeSpawnPointAvoidsExpandedLandscapeBar() {
        // MuMu 1600x900 @ 240dpi (density=1.5), expanded horizontal bar at [21..723, 306..390]
        val pt = OverlayController.computeSpawnPoint(
            stepIndex = 0,
            sw = 1600,
            sh = 900,
            barLeft = 21,
            barTop = 306,
            barRight = 723,
            barBottom = 390,
            density = 1.5f
        )
        assertTrue("cx=${pt.x} should be centered cleanly", pt.x in 700f..900f)
        // Must clear barBottom (390) with generous vertical margin so marker/area never overlaps bar
        assertTrue("cy=${pt.y} must clear expanded barBottom=390", pt.y >= 480f && pt.y <= 760f)

        // When bar sits across the center (e.g., dragged onto middle), spawn pushes cleanly below bar
        val pushed = OverlayController.computeSpawnPoint(
            stepIndex = 0,
            sw = 1600,
            sh = 900,
            barLeft = 400,
            barTop = 460,
            barRight = 1100,
            barBottom = 544,
            density = 1.5f
        )
        assertTrue("pushed.y=${pushed.y} must clear barBottom=544", pushed.y >= 620f && pushed.y <= 760f)
    }

    @Test
    fun adjustMultiTouchFingerCountScalesCleanlyWithinScreenBounds() {
        val action = ClickAction(
            type = ActionType.MULTI_TOUCH,
            x = 800f,
            y = 500f,
            multiPoints = mutableListOf(Point2D(690f, 500f), Point2D(910f, 500f))
        )
        OverlayController.adjustMultiTouchFingerCount(action, 4, 1600, 900)
        assertEquals(4, action.multiPoints.size)
        for (pt in action.multiPoints) {
            assertTrue("pt.x=${pt.x} out of bounds", pt.x in 80f..1520f)
            assertTrue("pt.y=${pt.y} out of bounds", pt.y in 100f..800f)
        }
        // Upper clamp to MAX_MULTI_TOUCH_FINGERS (6) and lower clamp to 2
        OverlayController.adjustMultiTouchFingerCount(action, 10, 1600, 900)
        assertEquals(OverlayController.MAX_MULTI_TOUCH_FINGERS, action.multiPoints.size)
        OverlayController.adjustMultiTouchFingerCount(action, 1, 1600, 900)
        assertEquals(2, action.multiPoints.size)
    }

    @Test
    fun expectedCanvasGesturesCountsDoubleClickAndExcludesGlobalKeys() {
        val task = ClickTask(
            name = "Mixed",
            loopCount = 3,
            actions = mutableListOf(
                ClickAction(type = ActionType.SINGLE_CLICK, repeatCount = 1),
                ClickAction(type = ActionType.DOUBLE_CLICK, repeatCount = 2), // 4 touches per loop
                ClickAction(type = ActionType.GLOBAL_BACK, repeatCount = 1),  // 0 canvas touches
                ClickAction(type = ActionType.SWIPE, repeatCount = 1)         // 1 touch per loop
            )
        )
        // (1 + 4 + 0 + 1) * 3 = 18
        assertEquals(18, TestActivity.expectedCanvasGestures(task))

        val inf = task.copy(loopCount = 0)
        assertEquals(0, TestActivity.expectedCanvasGestures(inf))
    }

    @Test
    fun computeRecorderBarWidthPxFitsLandscapeAndPortrait() {
        val landW = OverlayController.computeRecorderBarWidthPx(1600, isLandscape = true, density = 1.5f)
        assertTrue("landW=$landW should fit generously inside 1600px", landW in 900..1300)
        val portW = OverlayController.computeRecorderBarWidthPx(1080, isLandscape = false, density = 3.0f)
        assertEquals(1080 - 60, portW)
    }

    @Test
    fun pauseResumeAtLoopBoundaryNeverRepeatsCompletedLoop() {
        // Scenario 1: 2 steps, 2 loops — end of loop 1 advances to loop 2 step 0 (never replays loop 1)
        val afterLoop1 = GestureEngine.normalizeCursorAtBoundary(
            currentLoop = 1, stepIndex = 2, repeatIndex = 0, resumeFirstRepeat = true,
            actionCount = 2, loopCount = 2
        )
        assertFalse(afterLoop1.completedAllLoops)
        assertEquals(2, afterLoop1.currentLoop)
        assertEquals(0, afterLoop1.stepIndex)
        assertEquals(0, afterLoop1.repeatIndex)

        // Scenario 2: 2 steps, 2 loops — end of final loop marks completedAllLoops=true (never replays loop 2)
        val afterFinalLoop = GestureEngine.normalizeCursorAtBoundary(
            currentLoop = 2, stepIndex = 2, repeatIndex = 0, resumeFirstRepeat = true,
            actionCount = 2, loopCount = 2
        )
        assertTrue(afterFinalLoop.completedAllLoops)

        // Scenario 3: Mid-loop pause preserves exact step & repeatIndex
        val midLoop = GestureEngine.normalizeCursorAtBoundary(
            currentLoop = 1, stepIndex = 0, repeatIndex = 12, resumeFirstRepeat = false,
            actionCount = 1, loopCount = 1
        )
        assertFalse(midLoop.completedAllLoops)
        assertEquals(1, midLoop.currentLoop)
        assertEquals(0, midLoop.stepIndex)
        assertEquals(12, midLoop.repeatIndex)
        assertFalse(midLoop.resumeFirstRepeat)

        // Scenario 4: User deletes remaining steps while paused on final loop -> stops instead of looping extra time
        val editedShorterFinal = GestureEngine.normalizeCursorAtBoundary(
            currentLoop = 2, stepIndex = 1, repeatIndex = 0, resumeFirstRepeat = true,
            actionCount = 1, loopCount = 2
        )
        assertTrue(editedShorterFinal.completedAllLoops)

        // Scenario 5: Infinite loop (loopCount=0) advances cleanly to loop 2 step 0
        val infNext = GestureEngine.normalizeCursorAtBoundary(
            currentLoop = 1, stepIndex = 2, repeatIndex = 0, resumeFirstRepeat = true,
            actionCount = 2, loopCount = 0
        )
        assertFalse(infNext.completedAllLoops)
        assertEquals(2, infNext.currentLoop)
        assertEquals(0, infNext.stepIndex)
    }

    @Test
    fun resolveTrialOrientationMatchesLandscapeAndPortraitSchemes() {
        // Explicit landscape scheme (2400x1080) opened on portrait phone (1080x2400) -> auto-flip to LANDSCAPE
        val landTask = ClickTask(
            name = "GameCombo",
            refWidth = 2400,
            refHeight = 1080,
            actions = mutableListOf(ClickAction(type = ActionType.SINGLE_CLICK, x = 1950f, y = 780f))
        )
        val landOrient = TestActivity.resolveTrialOrientation(landTask, 1080, 2400)
        assertEquals(TestActivity.TrialOrientation.LANDSCAPE, landOrient)
        assertTrue(TestActivity.needsOrientationFlip(landOrient, 1080, 2400))
        assertFalse(TestActivity.needsOrientationFlip(landOrient, 2400, 1080))
        assertEquals(2400 to 1080, TestActivity.resolveTargetScreenSize(landOrient, 1080, 2400))

        // Explicit portrait scheme (1080x2400) opened on landscape tablet (1600x900) -> auto-flip to PORTRAIT
        val portTask = ClickTask(
            name = "FeedScroll",
            refWidth = 1080,
            refHeight = 2400,
            actions = mutableListOf(ClickAction(type = ActionType.SINGLE_CLICK, x = 540f, y = 1800f))
        )
        val portOrient = TestActivity.resolveTrialOrientation(portTask, 1600, 900)
        assertEquals(TestActivity.TrialOrientation.PORTRAIT, portOrient)
        assertTrue(TestActivity.needsOrientationFlip(portOrient, 1600, 900))
        assertEquals(900 to 1600, TestActivity.resolveTargetScreenSize(portOrient, 1600, 900))

        // Legacy task with refWidth=0 inferred from coordinates (x=1850 > shortSide 1080)
        val legacyLand = ClickTask(
            name = "Legacy",
            refWidth = 0,
            refHeight = 0,
            actions = mutableListOf(ClickAction(type = ActionType.SINGLE_CLICK, x = 1850f, y = 600f))
        )
        assertEquals(TestActivity.TrialOrientation.LANDSCAPE, TestActivity.resolveTrialOrientation(legacyLand, 1080, 2400))

        // Global-only task (no coordinates, no ref) stays in CURRENT orientation
        val globalOnly = ClickTask(
            name = "BackOnly",
            refWidth = 0,
            refHeight = 0,
            actions = mutableListOf(ClickAction(type = ActionType.GLOBAL_BACK))
        )
        assertEquals(TestActivity.TrialOrientation.CURRENT, TestActivity.resolveTrialOrientation(globalOnly, 1080, 2400))
        assertFalse(TestActivity.needsOrientationFlip(TestActivity.TrialOrientation.CURRENT, 1080, 2400))
    }

    @Test
    fun parseImportedTaskJsonRejectsBlankAndDuplicateNamesNeverStack() {
        var threwEmpty = false
        try {
            com.pure.clicker.data.TaskStore.parseImportedTaskJson("   ")
        } catch (_: IllegalArgumentException) {
            threwEmpty = true
        }
        assertTrue(threwEmpty)

        val firstCopy = com.pure.clicker.data.TaskStore.nextDuplicateName("连招A", setOf("连招A"))
        assertEquals("连招A (副本)", firstCopy)
        val secondCopy = com.pure.clicker.data.TaskStore.nextDuplicateName("连招A (副本)", setOf("连招A", "连招A (副本)"))
        assertEquals("连招A (副本 2)", secondCopy)
        val thirdCopy = com.pure.clicker.data.TaskStore.nextDuplicateName("连招A (副本 2)", setOf("连招A", "连招A (副本)", "连招A (副本 2)"))
        assertEquals("连招A (副本 3)", thirdCopy)
    }

    @Test
    fun planCardTapSwitchesFirstThenOpensEditorOnSecondTap() {
        // 1st tap on a non-current plan switches active task
        assertEquals(MainActivity.PlanCardTapAction.SWITCH_ACTIVE, MainActivity.resolvePlanCardTap(isCurrentlyActive = false))
        // 2nd tap (now current task) opens editor
        assertEquals(MainActivity.PlanCardTapAction.OPEN_EDITOR, MainActivity.resolvePlanCardTap(isCurrentlyActive = true))
    }

    @Test
    fun settingsNumericValidationRejectsOutOfRangeAndBlankFieldsExplicitly() {
        // Valid default-like values pass cleanly
        val ok = SettingsActivity.validateNumericSettings(
            intervalRaw = "100", pressRaw = "50", longPressRaw = "800", swipeRaw = "300",
            loopRaw = "0", maxRunSecRaw = "0", offsetRaw = "5", randDelayRaw = "5"
        )
        assertNull(ok.error)
        assertNotNull(ok.values)
        assertEquals(100L, ok.values!!.intervalMs)
        assertEquals(50L, ok.values!!.pressMs)
        assertEquals(800L, ok.values!!.longPressMs)
        assertEquals(300L, ok.values!!.swipeMs)

        // Below-min interval (5 < 10) rejected instead of silently clamped
        val badInterval = SettingsActivity.validateNumericSettings(
            intervalRaw = "5", pressRaw = "50", longPressRaw = "800", swipeRaw = "300",
            loopRaw = "0", maxRunSecRaw = "0", offsetRaw = "5", randDelayRaw = "5"
        )
        assertEquals(SettingsActivity.SettingsField.INTERVAL, badInterval.error?.field)

        // Blank press rejected instead of silently falling back
        val blankPress = SettingsActivity.validateNumericSettings(
            intervalRaw = "100", pressRaw = " ", longPressRaw = "800", swipeRaw = "300",
            loopRaw = "0", maxRunSecRaw = "0", offsetRaw = "5", randDelayRaw = "5"
        )
        assertEquals(SettingsActivity.SettingsField.PRESS, blankPress.error?.field)

        // Below-min longPress (100 < 200) rejected
        val badLong = SettingsActivity.validateNumericSettings(
            intervalRaw = "100", pressRaw = "50", longPressRaw = "100", swipeRaw = "300",
            loopRaw = "0", maxRunSecRaw = "0", offsetRaw = "5", randDelayRaw = "5"
        )
        assertEquals(SettingsActivity.SettingsField.LONG_PRESS, badLong.error?.field)

        // Above-max swipe (20000 > 10000) rejected
        val badSwipe = SettingsActivity.validateNumericSettings(
            intervalRaw = "100", pressRaw = "50", longPressRaw = "800", swipeRaw = "20000",
            loopRaw = "0", maxRunSecRaw = "0", offsetRaw = "5", randDelayRaw = "5"
        )
        assertEquals(SettingsActivity.SettingsField.SWIPE, badSwipe.error?.field)

        // Above-max offset (500 > 100) rejected
        val badOffset = SettingsActivity.validateNumericSettings(
            intervalRaw = "100", pressRaw = "50", longPressRaw = "800", swipeRaw = "300",
            loopRaw = "0", maxRunSecRaw = "0", offsetRaw = "500", randDelayRaw = "5"
        )
        assertEquals(SettingsActivity.SettingsField.OFFSET, badOffset.error?.field)

        // Above-max random delay (2500 > 1000) rejected
        val badRandDelay = SettingsActivity.validateNumericSettings(
            intervalRaw = "100", pressRaw = "50", longPressRaw = "800", swipeRaw = "300",
            loopRaw = "0", maxRunSecRaw = "0", offsetRaw = "5", randDelayRaw = "2500"
        )
        assertEquals(SettingsActivity.SettingsField.RANDOM_DELAY, badRandDelay.error?.field)
    }

    @Test
    fun overlayCounterLabelAndMarkerClampStayWithinBounds() {
        assertEquals("0次", OverlayController.formatRunCounterLabel(0))
        assertEquals("999次", OverlayController.formatRunCounterLabel(999))
        assertEquals("1234", OverlayController.formatRunCounterLabel(1234))
        assertEquals("1.2万", OverlayController.formatRunCounterLabel(12_345))
        assertEquals("15万", OverlayController.formatRunCounterLabel(150_000))

        val clampedLow = OverlayController.clampMarkerCenter(-40f, -15f, 1600, 900)
        assertEquals(8f, clampedLow.x, 0.01f)
        assertEquals(8f, clampedLow.y, 0.01f)
        val clampedHigh = OverlayController.clampMarkerCenter(1700f, 960f, 1600, 900)
        assertEquals(1592f, clampedHigh.x, 0.01f)
        assertEquals(892f, clampedHigh.y, 0.01f)
        val inBounds = OverlayController.clampMarkerCenter(800f, 450f, 1600, 900)
        assertEquals(800f, inBounds.x, 0.01f)
        assertEquals(450f, inBounds.y, 0.01f)
    }

    @Test
    fun validateTaskBoundsRejectsCrossOrientationEvenWhenCoordsFitNumerically() {
        val landscapeScheme = ClickTask(
            name = "横屏方案",
            refWidth = 1600,
            refHeight = 900,
            actions = mutableListOf(
                ClickAction(type = ActionType.SINGLE_CLICK, x = 500f, y = 400f),
                ClickAction(type = ActionType.SWIPE, x = 800f, y = 650f, endX = 800f, endY = 430f)
            )
        )
        // Allowed in matching landscape orientation
        assertNull(GestureEngine.validateTaskBounds(landscapeScheme, 1600, 900))
        // Blocked in portrait even though x <= 900 and y <= 1600
        val err = GestureEngine.validateTaskBounds(landscapeScheme, 900, 1600)
        assertNotNull(err)
        assertTrue(err!!.contains("横屏基准") && err.contains("竖屏"))

        // Global-only tasks (no coordinate markers) remain allowed across orientations
        val globalOnly = ClickTask(
            name = "仅返回",
            refWidth = 1600,
            refHeight = 900,
            actions = mutableListOf(ClickAction(type = ActionType.GLOBAL_BACK))
        )
        assertNull(GestureEngine.validateTaskBounds(globalOnly, 900, 1600))
    }

    @Test
    fun applyGlobalDefaultsOverwritesTimingsAndLoopsWhilePreservingCoords() {
        val settings = GlobalSettings(
            defaultClickIntervalMs = 25L,
            defaultPressDurationMs = 30L,
            defaultLongPressMs = 1200L,
            defaultSwipeDurationMs = 450L,
            defaultLoopCount = 8,
            overrideAllTasks = true
        )
        assertFalse(GlobalSettings().overrideAllTasks)
        assertTrue(settings.overrideAllTasks)

        val task = ClickTask(
            name = "旧方案",
            loopCount = 2,
            refWidth = 1600,
            refHeight = 900,
            actions = mutableListOf(
                ClickAction(type = ActionType.SINGLE_CLICK, x = 320f, y = 410f, pressDurationMs = 50L, intervalMs = 100L, repeatCount = 4, delayBeforeMs = 70L),
                ClickAction(type = ActionType.DOUBLE_CLICK, x = 500f, y = 420f, pressDurationMs = 50L, intervalMs = 200L),
                ClickAction(type = ActionType.LONG_PRESS, x = 600f, y = 500f, pressDurationMs = 800L, intervalMs = 200L),
                ClickAction(type = ActionType.AREA_CLICK, x = 700f, y = 450f, areaWidth = 260f, areaHeight = 180f, pressDurationMs = 50L, intervalMs = 150L),
                ClickAction(type = ActionType.MULTI_TOUCH, multiPoints = mutableListOf(Point2D(200f, 300f), Point2D(400f, 500f)), pressDurationMs = 45L, intervalMs = 150L),
                ClickAction(type = ActionType.SWIPE, x = 100f, y = 200f, endX = 900f, endY = 600f, pressDurationMs = 300L, intervalMs = 200L),
                ClickAction(type = ActionType.GLOBAL_BACK, pressDurationMs = 50L, intervalMs = 300L, delayBeforeMs = 90L)
            )
        )

        task.applyGlobalDefaults(settings)

        assertEquals("旧方案", task.name)
        assertEquals(8, task.loopCount)
        assertEquals(1600, task.refWidth)
        assertEquals(900, task.refHeight)

        // SINGLE_CLICK
        assertEquals(25L, task.actions[0].intervalMs)
        assertEquals(30L, task.actions[0].pressDurationMs)
        assertEquals(320f, task.actions[0].x, 0.01f)
        assertEquals(4, task.actions[0].repeatCount)
        assertEquals(70L, task.actions[0].delayBeforeMs)
        // DOUBLE_CLICK
        assertEquals(25L, task.actions[1].intervalMs)
        assertEquals(30L, task.actions[1].pressDurationMs)
        // LONG_PRESS
        assertEquals(25L, task.actions[2].intervalMs)
        assertEquals(1200L, task.actions[2].pressDurationMs)
        // AREA_CLICK
        assertEquals(25L, task.actions[3].intervalMs)
        assertEquals(30L, task.actions[3].pressDurationMs)
        assertEquals(260f, task.actions[3].areaWidth, 0.01f)
        // MULTI_TOUCH
        assertEquals(25L, task.actions[4].intervalMs)
        assertEquals(30L, task.actions[4].pressDurationMs)
        assertEquals(200f, task.actions[4].multiPoints[0].x, 0.01f)
        // SWIPE
        assertEquals(25L, task.actions[5].intervalMs)
        assertEquals(450L, task.actions[5].pressDurationMs)
        assertEquals(900f, task.actions[5].endX, 0.01f)
        // GLOBAL_BACK
        assertEquals(25L, task.actions[6].intervalMs)
        assertEquals(50L, task.actions[6].pressDurationMs)
        assertEquals(90L, task.actions[6].delayBeforeMs)
    }

    @Test
    fun markerWindowConfigSetsNotTouchableAndSafeAlphaAcrossStates() {
        val flagNotTouchable = android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val typeA11y = android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        val typeAppOverlay = android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

        val idle = OverlayController.computeMarkerWindowConfig(isRunning = false, isPaused = false, overlayType = typeA11y)
        assertTrue(idle.touchable)
        assertEquals(0, idle.flags and flagNotTouchable)
        assertEquals(1.0f, idle.alpha, 0.001f)

        val running = OverlayController.computeMarkerWindowConfig(isRunning = true, isPaused = false, overlayType = typeA11y)
        assertFalse(running.touchable)
        assertNotEquals(0, running.flags and flagNotTouchable)
        assertEquals(0.35f, running.alpha, 0.001f)

        val pausedA11y = OverlayController.computeMarkerWindowConfig(isRunning = false, isPaused = true, overlayType = typeA11y)
        assertFalse(pausedA11y.touchable)
        assertNotEquals(0, pausedA11y.flags and flagNotTouchable)
        assertEquals(0.55f, pausedA11y.alpha, 0.001f)

        // TYPE_APPLICATION_OVERLAY passthrough must cap alpha <= 0.45f for Android 12+ untrusted touch safety
        val pausedAppOverlay = OverlayController.computeMarkerWindowConfig(isRunning = false, isPaused = true, overlayType = typeAppOverlay)
        assertFalse(pausedAppOverlay.touchable)
        assertNotEquals(0, pausedAppOverlay.flags and flagNotTouchable)
        assertEquals(0.45f, pausedAppOverlay.alpha, 0.001f)
    }

    @Test
    fun unifiedActionFactoryAndPressBoundsMatchAcrossAllTypes() {
        val settings = GlobalSettings(
            defaultClickIntervalMs = 60L,
            defaultPressDurationMs = 35L,
            defaultLongPressMs = 950L,
            defaultSwipeDurationMs = 380L
        )
        val click = ClickAction.createDefault(ActionType.SINGLE_CLICK, settings, 800f, 450f, 1600, 900)
        assertEquals(35L, click.pressDurationMs)
        assertEquals(60L, click.intervalMs)

        val longPress = ClickAction.createDefault(ActionType.LONG_PRESS, settings, 800f, 450f, 1600, 900)
        assertEquals(950L, longPress.pressDurationMs)
        assertEquals(60L, longPress.intervalMs)

        val swipe = ClickAction.createDefault(ActionType.SWIPE, settings, 800f, 450f, 1600, 900)
        assertEquals(380L, swipe.pressDurationMs)
        assertEquals(60L, swipe.intervalMs)
        assertTrue(swipe.endY < swipe.y)

        val area = ClickAction.createDefault(ActionType.AREA_CLICK, settings, 800f, 450f, 1600, 900)
        assertEquals(220f, area.areaWidth, 0.01f)
        assertEquals(220f, area.areaHeight, 0.01f)

        val multi = ClickAction.createDefault(ActionType.MULTI_TOUCH, settings, 800f, 450f, 1600, 900)
        assertEquals(2, multi.multiPoints.size)

        assertEquals(InputBounds.MIN_PRESS_MS to InputBounds.MAX_PRESS_MS, InputBounds.pressRangeFor(ActionType.SINGLE_CLICK))
        assertEquals(InputBounds.MIN_LONG_PRESS_MS to InputBounds.MAX_LONG_PRESS_MS, InputBounds.pressRangeFor(ActionType.LONG_PRESS))
        assertEquals(InputBounds.MIN_SWIPE_MS to InputBounds.MAX_SWIPE_MS, InputBounds.pressRangeFor(ActionType.SWIPE))
    }
}
