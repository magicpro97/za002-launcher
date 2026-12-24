package com.magicpro97.za002launcher

import com.magicpro97.za002launcher.domain.Home
import com.magicpro97.za002launcher.domain.pane.FULLSCREEN_PREFERRED_PACKAGES
import com.magicpro97.za002launcher.domain.pane.PaneLaunchMode
import com.magicpro97.za002launcher.domain.pane.PaneSlot
import com.magicpro97.za002launcher.domain.pane.opposite
import com.magicpro97.za002launcher.domain.pane.parsePaneLaunchMode
import com.magicpro97.za002launcher.domain.pane.toLaunchMode
import com.magicpro97.za002launcher.domain.pane.toPaneSlotOrNull
import com.magicpro97.za002launcher.domain.quickapps.RADIO_PACKAGE
import com.magicpro97.za002launcher.ui.contrastOn
import com.magicpro97.za002launcher.ui.inkOn
import com.magicpro97.za002launcher.ui.launcherChromePalette
import android.view.WindowManager
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.magicpro97.za002launcher.data.AppEntry
import com.magicpro97.za002launcher.data.BUBBLE_SIZE_DP
import com.magicpro97.za002launcher.data.DEFAULT_BUBBLE_Y
import com.magicpro97.za002launcher.data.DefaultAppGridRepository
import com.magicpro97.za002launcher.data.pane.readPersistedPaneState
import com.magicpro97.za002launcher.data.pane.writeActivePaneState
import com.magicpro97.za002launcher.detect.ADAS_OVERLAY_WINDOW_FLAGS
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies 3-way [PaneLaunchMode] (`LEFT`, `RIGHT`, `FULLSCREEN`), smart full-screen defaults,
 * expand-to-fullscreen state transitions, IME-safe insets/restore/overlay guards, and exact
 * `RightRail` automotive touch-target geometry (<= 720 dp).
 */
class PaneLaunchAndImeTest {
    @Test
    fun ordinaryAndUnarmedReturnsKeepActiveRestoreRules() {
        val marker = OverlayReturnMarker()
        assertTrue(restoreActivePaneOnResume(true, true, marker.consumeAge(0), false))
        assertFalse(restoreActivePaneOnResume(false, true, null, false))
        assertFalse(restoreActivePaneOnResume(true, false, null, false))
        marker.record(true, 1)
        marker.clear() // 360 return
        assertTrue(restoreActivePaneOnResume(true, true, marker.consumeAge(2), false))
        marker.record(false, 3)
        assertTrue(restoreActivePaneOnResume(true, true, marker.consumeAge(4), false))
    }

    @Test
    fun freshOverlaySkipsOnlyTheResumeThatConsumesIt() {
        val marker = OverlayReturnMarker()
        marker.record(true, 1)
        assertFalse(restoreActivePaneOnResume(true, true, marker.consumeAge(LAUNCH_GRACE_MS), false))
        assertTrue(restoreActivePaneOnResume(true, true, marker.consumeAge(LAUNCH_GRACE_MS), false))
    }

    @Test
    fun expiredOverlayOrCameraPriorityKeepsRestore() {
        assertTrue(restoreActivePaneOnResume(true, true, LAUNCH_GRACE_MS, false))
        assertTrue(restoreActivePaneOnResume(true, true, 0L, true))
    }


    @Test
    fun paneLaunchModeParsesAndMapsToFloatingSlotsCleanly() {
        assertEquals(PaneLaunchMode.LEFT, parsePaneLaunchMode("LEFT"))
        assertEquals(PaneLaunchMode.RIGHT, parsePaneLaunchMode("RIGHT"))
        assertEquals(PaneLaunchMode.FULLSCREEN, parsePaneLaunchMode("FULLSCREEN"))
        assertEquals(PaneLaunchMode.LEFT, parsePaneLaunchMode(null))
        assertEquals(PaneLaunchMode.LEFT, parsePaneLaunchMode("UNKNOWN"))

        assertEquals(PaneSlot.LEFT, PaneLaunchMode.LEFT.toPaneSlotOrNull())
        assertEquals(PaneSlot.RIGHT, PaneLaunchMode.RIGHT.toPaneSlotOrNull())
        assertNull(PaneLaunchMode.FULLSCREEN.toPaneSlotOrNull())

        assertEquals(PaneLaunchMode.LEFT, PaneSlot.LEFT.toLaunchMode())
        assertEquals(PaneLaunchMode.RIGHT, PaneSlot.RIGHT.toLaunchMode())
    }

    @Test
    fun resolveTileLaunchModeRespectsThreeWaySelectorAndSmartFullScreenDefaults() {
        // FULLSCREEN mode launches every app full-screen on normal tap.
        for (pkg in listOf("com.android.chrome", "com.google.android.youtube", "com.termux", "com.android.settings")) {
            assertEquals(
                PaneLaunchMode.FULLSCREEN,
                resolveTileLaunchMode(pkg, PaneLaunchMode.FULLSCREEN, isLongPress = false),
            )
        }

        // Regular apps follow LEFT / RIGHT on tap and flip to opposite side on long-press.
        assertEquals(PaneLaunchMode.LEFT, resolveTileLaunchMode("com.android.chrome", PaneLaunchMode.LEFT))
        assertEquals(PaneLaunchMode.RIGHT, resolveTileLaunchMode("com.android.chrome", PaneLaunchMode.RIGHT))
        assertEquals(
            PaneLaunchMode.RIGHT,
            resolveTileLaunchMode("com.android.chrome", PaneLaunchMode.LEFT, isLongPress = true),
        )
        assertEquals(
            PaneLaunchMode.LEFT,
            resolveTileLaunchMode("com.android.chrome", PaneLaunchMode.RIGHT, isLongPress = true),
        )
        assertEquals(
            PaneLaunchMode.LEFT,
            resolveTileLaunchMode("com.android.chrome", PaneLaunchMode.FULLSCREEN, isLongPress = true),
        )

        // Termux and Android Settings default to FULLSCREEN on normal tap even when LEFT/RIGHT is selected,
        // while long-press explicitly places them into a floating side slot.
        for (pkg in FULLSCREEN_PREFERRED_PACKAGES) {
            assertEquals(PaneLaunchMode.FULLSCREEN, resolveTileLaunchMode(pkg, PaneLaunchMode.LEFT))
            assertEquals(PaneLaunchMode.FULLSCREEN, resolveTileLaunchMode(pkg, PaneLaunchMode.RIGHT))
            assertEquals(PaneLaunchMode.LEFT, resolveTileLaunchMode(pkg, PaneLaunchMode.LEFT, isLongPress = true))
            assertEquals(PaneLaunchMode.RIGHT, resolveTileLaunchMode(pkg, PaneLaunchMode.RIGHT, isLongPress = true))
            assertEquals(PaneLaunchMode.LEFT, resolveTileLaunchMode(pkg, PaneLaunchMode.FULLSCREEN, isLongPress = true))
        }
    }

    @Test
    fun expandAndFullScreenTransitionsClearActivePaneWhilePreservingTargetMode() {
        val initial = FloatingPaneState(targetMode = PaneLaunchMode.RIGHT)
        assertFalse(initial.isActive)

        val floatingRight = initial.afterFloatingLaunch(PaneSlot.RIGHT, "com.android.chrome")
        assertTrue(floatingRight.isActive)
        assertEquals(PaneSlot.RIGHT, floatingRight.activeSlot)
        assertEquals("com.android.chrome", floatingRight.activePackage)
        assertTrue(floatingRight.columnTaken)
        assertEquals(PaneLaunchMode.RIGHT, floatingRight.targetMode)

        val expanded = floatingRight.afterFullScreenTransition()
        assertFalse(expanded.isActive)
        assertNull(expanded.activeSlot)
        assertNull(expanded.activePackage)
        assertFalse(expanded.columnTaken)
        // Expanding a floating pane must NOT overwrite the user's persisted selector preference.
        assertEquals(PaneLaunchMode.RIGHT, expanded.targetMode)

        val fullMode = FloatingPaneState(targetMode = PaneLaunchMode.FULLSCREEN)
            .afterFloatingLaunch(PaneSlot.LEFT, "com.google.android.apps.maps")
        assertEquals(PaneLaunchMode.FULLSCREEN, fullMode.targetMode)
        assertFalse(fullMode.columnTaken)
        val cleared = fullMode.afterFullScreenTransition()
        assertFalse(cleared.isActive)
        assertEquals(PaneLaunchMode.FULLSCREEN, cleared.targetMode)
    }

    @Test
    fun imeSafeSystemBarGuardBlocksRehideWhenImeOrFloatingPaneOrUnfocused() {
        // Only allowed when launcher is visible, holds focus, IME is closed, and no floating pane is up.
        assertTrue(
            shouldRehideSystemBars(
                launcherVisible = true,
                hasWindowFocus = true,
                imeVisible = false,
                paneActive = false,
            ),
        )
        // Must NEVER re-hide system bars while IME is visible.
        assertFalse(
            shouldRehideSystemBars(
                launcherVisible = true,
                hasWindowFocus = true,
                imeVisible = true,
                paneActive = false,
            ),
        )
        // Must NEVER re-hide while launcher lacks window focus (floating app or dialog is focused).
        assertFalse(
            shouldRehideSystemBars(
                launcherVisible = true,
                hasWindowFocus = false,
                imeVisible = false,
                paneActive = false,
            ),
        )
        // Must NEVER re-hide while a floating pane app is active on top of Home.
        assertFalse(
            shouldRehideSystemBars(
                launcherVisible = true,
                hasWindowFocus = true,
                imeVisible = false,
                paneActive = true,
            ),
        )
        // Must NEVER re-hide when launcher is hidden.
        assertFalse(
            shouldRehideSystemBars(
                launcherVisible = false,
                hasWindowFocus = true,
                imeVisible = false,
                paneActive = false,
            ),
        )
    }

    @Test
    fun floatingPaneRestoreGuardSkipsWhenImeIsActiveOrNotDefaultHome() {
        assertTrue(
            shouldRestoreFloatingPane(
                launcherVisible = true,
                paneUp = true,
                hasActiveTarget = true,
                isDefaultHome = true,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldRestoreFloatingPane(
                launcherVisible = true,
                paneUp = true,
                hasActiveTarget = true,
                isDefaultHome = true,
                imeVisible = true,
            ),
        )
        assertFalse(
            shouldRestoreFloatingPane(
                launcherVisible = true,
                paneUp = false,
                hasActiveTarget = true,
                isDefaultHome = true,
                imeVisible = false,
            ),
        )
        assertFalse(
            shouldRestoreFloatingPane(
                launcherVisible = true,
                paneUp = true,
                hasActiveTarget = true,
                isDefaultHome = false,
                imeVisible = false,
            ),
        )
    }

    @Test
    fun stoppedHomeOffersButtonOnlyForExternalPaneWithoutCameraPriority() {
        fun offer(
            up: Boolean = true,
            pkg: String? = "com.google.android.youtube",
            reversing: Boolean = false,
            camera360: Boolean = false,
            handover: Boolean = false,
        ) = shouldOfferFullscreenHome(up, pkg, "home", reversing, camera360, handover)

        assertTrue(offer())
        assertFalse(offer(up = false))
        assertFalse(offer(pkg = null))
        assertFalse(offer(pkg = "home"))
        assertFalse(offer(reversing = true))
        assertFalse(offer(camera360 = true))
        assertFalse(offer(handover = true))
    }

    @Test
    fun alreadyResumedPaneSurvivesGraceWithoutEventsUntilAnotherAppResumes() {
        val youtube = "com.google.android.youtube"
        fun afterGrace(lastResumed: String?) =
            keepFullscreenHomeButton(youtube, lastResumed, inLaunchGrace = false, homeHasFocus = false)

        assertTrue(afterGrace(initialResumedPackage(youtube, assumeForeground = true)))
        assertFalse(afterGrace("com.android.settings"))
        assertFalse(afterGrace(initialResumedPackage(youtube, assumeForeground = false)))
    }

    @Test
    fun fullscreenHomeButtonIsTouchableWithoutTakingFocusAndLeavesWithTheExpandedApp() {
        val flags = FULLSCREEN_HOME_WINDOW_FLAGS
        assertEquals(
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            flags,
        )
        val youtube = "com.google.android.youtube"
        assertTrue(keepFullscreenHomeButton(youtube, null, inLaunchGrace = true, homeHasFocus = true))
        assertTrue(keepFullscreenHomeButton(youtube, youtube, inLaunchGrace = false, homeHasFocus = false))
        assertFalse(keepFullscreenHomeButton(youtube, null, inLaunchGrace = false, homeHasFocus = false))
        assertFalse(keepFullscreenHomeButton(youtube, "com.android.settings", inLaunchGrace = true, homeHasFocus = false))
        assertFalse(keepFullscreenHomeButton(youtube, youtube, inLaunchGrace = false, homeHasFocus = true))
    }

    @Test
    fun adasOverlayFlagsAreStrictlyNonFocusableAndNonImeIntercepting() {
        assertTrue(
            "ADAS overlay must set FLAG_NOT_FOCUSABLE",
            (ADAS_OVERLAY_WINDOW_FLAGS and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0,
        )
        assertTrue(
            "ADAS overlay must set FLAG_NOT_TOUCH_MODAL",
            (ADAS_OVERLAY_WINDOW_FLAGS and WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL) != 0,
        )
        assertEquals(
            "ADAS overlay must NEVER set FLAG_ALT_FOCUSABLE_IM",
            0,
            ADAS_OVERLAY_WINDOW_FLAGS and WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM,
        )
    }

    @Test
    fun rightRailFitsAllFiveButtonsVolumeRockerAndBubbleWithin720DpWith48DpMinimumTargets() {
        assertEquals(5, Home.RIGHT_RAIL_Y.size)
        assertTrue("right rail buttons must be >= 48 dp", Home.RIGHT_RAIL_BTN_H >= 48)
        val half = Home.RIGHT_RAIL_BTN_H / 2
        var prevBottom = 0
        Home.RIGHT_RAIL_Y.forEachIndexed { idx, centerY ->
            val top = centerY - half
            val bottom = centerY + half
            assertTrue("button $idx top ($top) overlaps previous ($prevBottom)", top >= prevBottom)
            prevBottom = bottom
        }
        assertTrue(
            "volume rocker (${Home.RIGHT_RAIL_VOL_TOP}) must start strictly below last button ($prevBottom)",
            Home.RIGHT_RAIL_VOL_TOP > prevBottom,
        )
        val volHalfH = Home.RIGHT_RAIL_VOL_H / 2
        assertTrue("each volume rocker half ($volHalfH dp) must be >= 48 dp", volHalfH >= 48)
        val volBottom = Home.RIGHT_RAIL_VOL_TOP + Home.RIGHT_RAIL_VOL_H
        assertTrue("volume rocker bottom ($volBottom) must clear default 360 bubble ($DEFAULT_BUBBLE_Y)", volBottom < DEFAULT_BUBBLE_Y)
        assertTrue("total right-rail content including bubble must fit <= ${Home.H} dp", DEFAULT_BUBBLE_Y + BUBBLE_SIZE_DP <= Home.H)

        // Expand button uses palette.green and Close uses palette.danger in both DAY and NIGHT themes; verify WCAG AA.
        for (night in listOf(false, true)) {
            val palette = launcherChromePalette(night)
            val greenRatio = inkOn(palette.green).contrastOn(palette.green)
            assertTrue("expand green contrast (night=$night): ${"%.2f".format(greenRatio)}:1 < 4.5:1", greenRatio >= 4.5)
            val dangerRatio = inkOn(palette.danger).contrastOn(palette.danger)
            assertTrue("close danger contrast (night=$night): ${"%.2f".format(dangerRatio)}:1 < 4.5:1", dangerRatio >= 4.5)
        }
    }

    @Test
    fun swapPaneAndTargetPaneTransitionsKeepStateConsistent() {
        // Active LEFT app swaps cleanly to RIGHT, syncing targetMode to RIGHT and setting columnTaken.
        val leftActive = FloatingPaneState(targetMode = PaneLaunchMode.LEFT)
            .afterFloatingLaunch(PaneSlot.LEFT, "com.google.android.apps.maps")
        val swappedToRight = leftActive.afterSwap()
        assertEquals(PaneSlot.RIGHT, swappedToRight.activeSlot)
        assertEquals("com.google.android.apps.maps", swappedToRight.activePackage)
        assertTrue(swappedToRight.columnTaken)
        assertEquals(PaneLaunchMode.RIGHT, swappedToRight.targetMode)

        // Swapping back moves RIGHT -> LEFT, clears columnTaken, and syncs targetMode to LEFT.
        val swappedBackToLeft = swappedToRight.afterSwap()
        assertEquals(PaneSlot.LEFT, swappedBackToLeft.activeSlot)
        assertEquals("com.google.android.apps.maps", swappedBackToLeft.activePackage)
        assertFalse(swappedBackToLeft.columnTaken)
        assertEquals(PaneLaunchMode.LEFT, swappedBackToLeft.targetMode)

        // Explicit FULLSCREEN targetMode is preserved when swapping an active floating pane.
        val explicitFull = FloatingPaneState(targetMode = PaneLaunchMode.FULLSCREEN)
            .afterFloatingLaunch(PaneSlot.LEFT, "com.google.android.apps.maps")
            .afterSwap()
        assertEquals(PaneSlot.RIGHT, explicitFull.activeSlot)
        assertTrue(explicitFull.columnTaken)
        assertEquals(PaneLaunchMode.FULLSCREEN, explicitFull.targetMode)

        // Idle swap toggles targetMode LEFT ↔ RIGHT (and FULLSCREEN -> LEFT).
        val idleLeft = FloatingPaneState(targetMode = PaneLaunchMode.LEFT)
        assertEquals(PaneLaunchMode.RIGHT, idleLeft.afterSwap().targetMode)
        assertEquals(PaneLaunchMode.LEFT, idleLeft.afterSwap().afterSwap().targetMode)
        assertEquals(
            PaneLaunchMode.LEFT,
            FloatingPaneState(targetMode = PaneLaunchMode.FULLSCREEN).afterSwap().targetMode,
        )

        // Selecting a new targetPane does not drop the currently active floating pane.
        val updatedTarget = swappedToRight.afterSelectTarget(PaneLaunchMode.FULLSCREEN)
        assertEquals(PaneLaunchMode.FULLSCREEN, updatedTarget.targetMode)
        assertEquals(PaneSlot.RIGHT, updatedTarget.activeSlot)
        assertEquals("com.google.android.apps.maps", updatedTarget.activePackage)
    }

    @Test
    fun swappingToRightKeepsSubsequentRailGridAndActivityCenterLaunchesInRightBounds() {
        // 1. Open Maps in LEFT, then tap swap (⇄) to move it to RIGHT.
        val stateAfterSwap = FloatingPaneState(targetMode = PaneLaunchMode.LEFT)
            .afterFloatingLaunch(PaneSlot.LEFT, "com.google.android.apps.maps")
            .afterSwap()
        assertEquals(PaneSlot.RIGHT, stateAfterSwap.activeSlot)
        assertEquals(PaneLaunchMode.RIGHT, stateAfterSwap.targetMode)
        assertTrue(stateAfterSwap.columnTaken)

        val expectedRightBounds = intArrayOf(1040, 64, 1504, 720)

        // 2. Tapping any app on LeftRail (Map/YouTube/Chrome/EQ), RightRail (Radio), or 360 stays in RIGHT.
        val leftRailSlot = resolveFloatingLaunchSlot(
            activeSlot = stateAfterSwap.activeSlot,
            targetMode = stateAfterSwap.targetMode,
            fallbackSlot = PaneSlot.LEFT,
        )
        assertEquals(PaneSlot.RIGHT, leftRailSlot)
        assertArrayEquals(expectedRightBounds, paneSlotEdges(leftRailSlot, 1f, 1600, 720))

        val rightRailSlot = resolveFloatingLaunchSlot(
            activeSlot = stateAfterSwap.activeSlot,
            targetMode = stateAfterSwap.targetMode,
            fallbackSlot = PaneSlot.RIGHT,
        )
        assertEquals(PaneSlot.RIGHT, rightRailSlot)
        assertArrayEquals(expectedRightBounds, paneSlotEdges(rightRailSlot, 1f, 1600, 720))

        // 3. Tapping another regular app in App Grid opens in RIGHT (even if it previously ran in LEFT).
        val gridMode = resolveTileLaunchMode(
            packageName = "com.google.android.youtube",
            selectedMode = stateAfterSwap.targetMode,
            isLongPress = false,
        )
        assertEquals(PaneLaunchMode.RIGHT, gridMode)
        val gridSlot = gridMode.toPaneSlotOrNull()!!
        assertEquals(PaneSlot.RIGHT, gridSlot)
        assertArrayEquals(expectedRightBounds, paneSlotEdges(gridSlot, 1f, 1600, 720))

        // 4. Opening an app from Activity Center stays in RIGHT.
        val notifMode = resolveNotificationLaunchMode(
            packageName = "com.android.chrome",
            activeSlot = stateAfterSwap.activeSlot,
            targetMode = stateAfterSwap.targetMode,
        )
        assertEquals(PaneLaunchMode.RIGHT, notifMode)

        // 5. After launching the second app into RIGHT, state remains consistently RIGHT.
        val afterSecondLaunch = stateAfterSwap.afterFloatingLaunch(gridSlot, "com.google.android.youtube")
        assertEquals(PaneSlot.RIGHT, afterSecondLaunch.activeSlot)
        assertEquals("com.google.android.youtube", afterSecondLaunch.activePackage)
        assertEquals(PaneLaunchMode.RIGHT, afterSecondLaunch.targetMode)
        assertTrue(afterSecondLaunch.columnTaken)
    }

    @Test
    fun explicitLeftOrFullscreenSelectionAndSmartDefaultsStillOverrideRightPane() {
        val rightActive = FloatingPaneState(targetMode = PaneLaunchMode.LEFT)
            .afterFloatingLaunch(PaneSlot.RIGHT, "com.google.android.youtube")
        assertEquals(PaneLaunchMode.RIGHT, rightActive.targetMode)

        // Explicit user choice of LEFT overrides the active RIGHT pane for next launch.
        val choseLeft = rightActive.afterSelectTarget(PaneLaunchMode.LEFT)
        assertEquals(PaneLaunchMode.LEFT, resolveTileLaunchMode("com.android.chrome", choseLeft.targetMode))
        assertEquals(
            PaneSlot.LEFT,
            resolveFloatingLaunchSlot(choseLeft.activeSlot, choseLeft.targetMode, PaneSlot.LEFT),
        )
        assertEquals(
            PaneLaunchMode.LEFT,
            resolveNotificationLaunchMode("com.android.chrome", choseLeft.activeSlot, choseLeft.targetMode),
        )

        // Explicit user choice of FULLSCREEN opens Grid & Activity Center apps full-screen, while
        // floating-only Rail buttons still stay in activeSlot (RIGHT) instead of jumping to LEFT.
        val choseFull = rightActive.afterSelectTarget(PaneLaunchMode.FULLSCREEN)
        assertEquals(PaneLaunchMode.FULLSCREEN, resolveTileLaunchMode("com.android.chrome", choseFull.targetMode))
        assertEquals(
            PaneLaunchMode.FULLSCREEN,
            resolveNotificationLaunchMode("com.android.chrome", choseFull.activeSlot, choseFull.targetMode),
        )
        assertEquals(
            PaneSlot.RIGHT,
            resolveFloatingLaunchSlot(choseFull.activeSlot, choseFull.targetMode, PaneSlot.LEFT),
        )

        // Fullscreen-preferred apps (Termux / Settings) still default to FULLSCREEN on normal tap
        // even when RIGHT is active, while long-press forces them into RIGHT.
        for (pkg in FULLSCREEN_PREFERRED_PACKAGES) {
            assertEquals(PaneLaunchMode.FULLSCREEN, resolveTileLaunchMode(pkg, rightActive.targetMode))
            assertEquals(
                PaneLaunchMode.FULLSCREEN,
                resolveNotificationLaunchMode(pkg, rightActive.activeSlot, rightActive.targetMode),
            )
            assertEquals(
                PaneLaunchMode.RIGHT,
                resolveTileLaunchMode(pkg, rightActive.targetMode, isLongPress = true),
            )
        }
    }

    @Test
    fun persistedRightSlotSurvivesColdStartViaDataStoreAndClearsStaleLeftSlot() = runTest {
        val state = MutableStateFlow(emptyPreferences())
        val ds1 = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = state
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                val updated = transform(state.value)
                state.value = updated
                return updated
            }
        }
        // First open Maps in LEFT, then move Maps to RIGHT with synced targetPane=RIGHT.
        writeActivePaneState(ds1, PaneSlot.LEFT, "com.google.android.apps.maps/.MapsActivity", PaneLaunchMode.LEFT)
        writeActivePaneState(ds1, PaneSlot.RIGHT, "com.google.android.apps.maps/.MapsActivity", PaneLaunchMode.RIGHT)

        // Simulate cold start with a fresh DataStore reader hydrated from persisted Preferences snapshot.
        val coldSnapshot = MutableStateFlow(state.value.toPreferences())
        val ds2 = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = coldSnapshot
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                val updated = transform(coldSnapshot.value)
                coldSnapshot.value = updated
                return updated
            }
        }
        val restored = readPersistedPaneState(ds2)
        assertEquals(PaneSlot.RIGHT, restored.activeSlot)
        assertEquals(PaneLaunchMode.RIGHT, restored.targetPane)
        assertEquals("com.google.android.apps.maps/.MapsActivity", restored.activeApp)
        assertEquals("com.google.android.apps.maps/.MapsActivity", restored.rightApp)
        assertNull("moving Maps from LEFT to RIGHT must clear stale leftApp", restored.leftApp)
        assertEquals(
            PaneLaunchMode.RIGHT,
            resolveRestoredTargetPane(restored.targetPane, restored.activeSlot, restored.activeApp),
        )

        // Closing active pane preserves targetPane=RIGHT for subsequent launches.
        writeActivePaneState(ds2, null, null, syncedTargetPane = null)
        val afterClose = readPersistedPaneState(ds2)
        assertNull(afterClose.activeSlot)
        assertNull(afterClose.activeApp)
        assertEquals(PaneLaunchMode.RIGHT, afterClose.targetPane)
        assertEquals(
            PaneLaunchMode.RIGHT,
            resolveRestoredTargetPane(afterClose.targetPane, afterClose.activeSlot, afterClose.activeApp),
        )

        // Legacy migration safeguard: activeSlot=RIGHT with stale targetPane=LEFT resolves to RIGHT,
        // while explicit FULLSCREEN is preserved.
        assertEquals(
            PaneLaunchMode.RIGHT,
            resolveRestoredTargetPane(PaneLaunchMode.LEFT, PaneSlot.RIGHT, "com.android.chrome/.Main"),
        )
        assertEquals(
            PaneLaunchMode.FULLSCREEN,
            resolveRestoredTargetPane(PaneLaunchMode.FULLSCREEN, PaneSlot.RIGHT, "com.android.chrome/.Main"),
        )
    }

    @Test
    fun rightPaneHeaderStateAdaptsToRightAppLeftAppAndIdleStates() {
        // 1. Active app in RIGHT -> ActiveRightApp with resolved label.
        val rightState = resolveRightPaneHeaderState(
            activeSlot = PaneSlot.RIGHT,
            activePackage = "com.google.android.youtube",
            activeLabel = "YouTube",
            showMedia = true,
            showCalendar = true,
        )
        assertEquals(RightPaneHeaderState.ActiveRightApp("YouTube"), rightState)

        // Blank label falls back cleanly.
        val fallbackRight = resolveRightPaneHeaderState(
            activeSlot = PaneSlot.RIGHT,
            activePackage = "com.example.app",
            activeLabel = "  ",
            showMedia = true,
            showCalendar = false,
            fallbackLabel = "Khung phải",
        )
        assertEquals(RightPaneHeaderState.ActiveRightApp("Khung phải"), fallbackRight)

        // 2. Active app in LEFT -> WidgetControls with 1-tap move-to-right enabled.
        val leftState = resolveRightPaneHeaderState(
            activeSlot = PaneSlot.LEFT,
            activePackage = "com.google.android.apps.maps",
            activeLabel = "Maps",
            showMedia = true,
            showCalendar = false,
        )
        assertEquals(
            RightPaneHeaderState.WidgetControls(
                showMedia = true,
                showCalendar = false,
                canMoveLeftAppToRight = true,
            ),
            leftState,
        )

        // 3. No active pane -> WidgetControls with move-to-right hidden.
        val idleState = resolveRightPaneHeaderState(
            activeSlot = null,
            activePackage = null,
            activeLabel = null,
            showMedia = false,
            showCalendar = true,
        )
        assertEquals(
            RightPaneHeaderState.WidgetControls(
                showMedia = false,
                showCalendar = true,
                canMoveLeftAppToRight = false,
            ),
            idleState,
        )

        // Label resolution uses tiles first, then vendor fallbacks, then package segment.
        val tiles = listOf(AppEntry("com.google.android.youtube", "YouTube", component = null))
        assertEquals("YouTube", resolveActivePaneLabel("com.google.android.youtube", tiles))
        assertEquals("Radio", resolveActivePaneLabel(RADIO_PACKAGE, tiles))
        assertEquals("Camera 360", resolveActivePaneLabel(DefaultAppGridRepository.CAM360_PACKAGE, tiles))
        assertEquals("Âm thanh / EQ", resolveActivePaneLabel("com.hcn.autoeq", tiles))
        assertEquals("Maps", resolveActivePaneLabel("com.google.android.apps.maps", tiles))
        assertNull(resolveActivePaneLabel(null, tiles))
    }
}
