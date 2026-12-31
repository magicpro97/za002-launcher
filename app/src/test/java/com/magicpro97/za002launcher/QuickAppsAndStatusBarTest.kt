package com.magicpro97.za002launcher

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.magicpro97.za002launcher.data.DefaultAppGridRepository
import com.magicpro97.za002launcher.data.readPersistedCam360AndQuickPrefs
import com.magicpro97.za002launcher.data.pane.readPersistedPaneState
import com.magicpro97.za002launcher.data.quickapps.resetQuickAppsInDataStore
import com.magicpro97.za002launcher.data.pane.sanitizePersistedPaneState
import com.magicpro97.za002launcher.data.pane.writeActivePaneState
import com.magicpro97.za002launcher.data.quickapps.writeQuickSlotFullscreen
import com.magicpro97.za002launcher.data.quickapps.writeQuickSlotPackage
import com.magicpro97.za002launcher.data.camera.writeReplaceStock360Enabled
import com.magicpro97.za002launcher.data.writeReturnHomeAfterBootEnabled
import com.magicpro97.za002launcher.data.camera.writeTurnSignalCamEnabled
import com.magicpro97.za002launcher.domain.HomeEditEpoch
import com.magicpro97.za002launcher.domain.HomeEditFocus
import com.magicpro97.za002launcher.domain.HomeEditPermit
import com.magicpro97.za002launcher.domain.CAR_SETTINGS_PACKAGE
import com.magicpro97.za002launcher.domain.pane.PaneLaunchMode
import com.magicpro97.za002launcher.domain.pane.PaneSlot
import com.magicpro97.za002launcher.domain.pane.isAlwaysFullscreenPackage
import com.magicpro97.za002launcher.domain.quickapps.QuickLaunchSlot
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickAppsAndStatusBarTest {

    @Test
    fun statusBarPolicyHidesStatusBarAcrossFloatingAppsWithoutDisturbingIme() {
        val policy = resolveStatusBarPolicyControl("com.magicpro97.za002launcher")
        assertEquals(
            "immersive.status=apps:immersive.navigation=com.magicpro97.za002launcher",
            policy,
        )
        assertFalse("must never force global immersive.full=*", policy.contains("immersive.full=*"))

        // Hiding ONLY the top status bar stays allowed when Home has focus & IME is closed
        // (even while a floating pane app is active), while strictly blocked when IME is visible.
        assertTrue(shouldHideStatusBarOnly(launcherVisible = true, hasWindowFocus = true, imeVisible = false))
        assertFalse(shouldHideStatusBarOnly(launcherVisible = true, hasWindowFocus = true, imeVisible = true))
        assertFalse(shouldHideStatusBarOnly(launcherVisible = true, hasWindowFocus = false, imeVisible = false))
        assertFalse(shouldHideStatusBarOnly(launcherVisible = false, hasWindowFocus = true, imeVisible = false))

        assertTrue(shouldScheduleStatusBarRehide(launcherVisible = true, hasWindowFocus = true, imeVisible = false, statusBarVisible = true))
        assertFalse(shouldScheduleStatusBarRehide(launcherVisible = true, hasWindowFocus = true, imeVisible = true, statusBarVisible = true))
        assertFalse(shouldScheduleStatusBarRehide(launcherVisible = true, hasWindowFocus = true, imeVisible = false, statusBarVisible = false))
    }

    @Test
    fun app360AndAudioEqAlwaysResolveToFullScreenRegardlessOfSelectedPaneOrLongPress() {
        val alwaysFullPkgs = listOf(
            DefaultAppGridRepository.CAM360_PACKAGE,
            "com.hcn.autoeq",
            "com.hcn.dsp",
            "com.tmas.dsp",
            "com.android.musicfx",
            CAR_SETTINGS_PACKAGE,
        )
        for (pkg in alwaysFullPkgs) {
            assertTrue("$pkg must be always fullscreen", isAlwaysFullscreenPackage(pkg))
            for (mode in PaneLaunchMode.entries) {
                assertEquals(
                    "$pkg tap in $mode",
                    PaneLaunchMode.FULLSCREEN,
                    resolveTileLaunchMode(pkg, mode, isLongPress = false),
                )
                assertEquals(
                    "$pkg long-press in $mode",
                    PaneLaunchMode.FULLSCREEN,
                    resolveTileLaunchMode(pkg, mode, isLongPress = true),
                )
            }
            assertEquals(
                "$pkg from notification",
                PaneLaunchMode.FULLSCREEN,
                resolveNotificationLaunchMode(pkg, PaneSlot.RIGHT, PaneLaunchMode.RIGHT),
            )
        }
    }

    @Test
    fun quickAppsAndCam360PrefsPersistDefaultsOverridesResetAndUninstalledFallback() = runTest {
        val state = MutableStateFlow(emptyPreferences())
        val ds = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = state
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                val updated = transform(state.value)
                state.value = updated
                return updated
            }
        }

        // 1. Fresh DataStore defaults: turnSignalCam=true, replaceStock360=true, AUDIO/VOICE fullscreen.
        val defaults = readPersistedCam360AndQuickPrefs(ds)
        assertTrue(defaults.turnSignalCamEnabled)
        assertTrue(defaults.replaceStock360Enabled)
        assertNull(defaults.quickApps.navPkg)
        assertTrue(defaults.quickApps.isFullscreen(QuickLaunchSlot.AUDIO))
        assertTrue(defaults.quickApps.isFullscreen(QuickLaunchSlot.VOICE))
        assertFalse(defaults.quickApps.isFullscreen(QuickLaunchSlot.NAV))
        assertFalse(defaults.quickApps.isFullscreen(QuickLaunchSlot.MEDIA1))
        assertFalse(defaults.quickApps.isFullscreen(QuickLaunchSlot.BROWSER))
        assertFalse(defaults.quickApps.isFullscreen(QuickLaunchSlot.RADIO))

        // 2. Persist custom overrides + fullscreen toggles + Cam 360 toggles.
        writeTurnSignalCamEnabled(ds, false)
        writeReplaceStock360Enabled(ds, false)
        writeQuickSlotPackage(ds, QuickLaunchSlot.NAV, "com.waze")
        writeQuickSlotFullscreen(ds, QuickLaunchSlot.NAV, true)
        writeQuickSlotPackage(ds, QuickLaunchSlot.MEDIA1, "com.spotify.music")
        writeQuickSlotPackage(ds, QuickLaunchSlot.RADIO, "com.zing.mp3")

        val saved = readPersistedCam360AndQuickPrefs(ds)
        assertFalse(saved.turnSignalCamEnabled)
        assertFalse(saved.replaceStock360Enabled)
        assertEquals("com.waze", saved.quickApps.customPackageFor(QuickLaunchSlot.NAV))
        assertTrue(saved.quickApps.isFullscreen(QuickLaunchSlot.NAV))
        assertEquals("com.spotify.music", saved.quickApps.customPackageFor(QuickLaunchSlot.MEDIA1))
        assertEquals("com.zing.mp3", saved.quickApps.customPackageFor(QuickLaunchSlot.RADIO))
        assertTrue("com.waze" in saved.quickApps.extraFullscreenPackages())
        assertTrue(isQuickSlotActive(QuickLaunchSlot.NAV, "com.waze", saved.quickApps))
        assertFalse(isQuickSlotActive(QuickLaunchSlot.NAV, "com.google.android.apps.maps", saved.quickApps))

        // 3. Resolution uses installed custom app; falls back safely to system default if uninstalled.
        val installed = setOf("com.waze", "com.google.android.apps.maps", "com.google.android.youtube", "com.hcn.autoeq")
        val navCustom = resolveQuickSlotTarget(QuickLaunchSlot.NAV, saved.quickApps, { it in installed })
        assertEquals("com.waze", navCustom.packageName)
        assertTrue(navCustom.isCustom)
        assertTrue(navCustom.launchFullscreen)

        val mediaUninstalled = resolveQuickSlotTarget(QuickLaunchSlot.MEDIA1, saved.quickApps, { it in installed })
        assertEquals("com.google.android.youtube", mediaUninstalled.packageName)
        assertFalse(mediaUninstalled.isCustom)
        assertFalse(mediaUninstalled.launchFullscreen)

        // Audio slot defaults to Full-Screen even if fullscreen flag were toggled off for built-in EQ.
        val audioRes = resolveQuickSlotTarget(
            QuickLaunchSlot.AUDIO,
            saved.quickApps.withFullscreen(QuickLaunchSlot.AUDIO, false),
            { it in installed },
        )
        assertEquals("com.hcn.autoeq", audioRes.packageName)
        assertTrue(audioRes.launchFullscreen)

        // 4. Reset quick apps restores all overrides & default fullscreen set cleanly.
        resetQuickAppsInDataStore(ds)
        val afterReset = readPersistedCam360AndQuickPrefs(ds)
        assertNull(afterReset.quickApps.navPkg)
        assertNull(afterReset.quickApps.media1Pkg)
        assertNull(afterReset.quickApps.radioPkg)
        assertFalse(afterReset.quickApps.isFullscreen(QuickLaunchSlot.NAV))
        assertTrue(afterReset.quickApps.isFullscreen(QuickLaunchSlot.AUDIO))
    }

    @Test
    fun queuedQuickAppWritesRecheckAuthorizationInsideDataStoreTransform() = runTest {
        val state = MutableStateFlow(emptyPreferences())
        var allowed = true
        var revokeBeforeTransform = false
        val ds = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = state
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                if (revokeBeforeTransform) allowed = false
                val updated = transform(state.value)
                state.value = updated
                return updated
            }
        }
        writeQuickSlotPackage(ds, QuickLaunchSlot.NAV, "com.waze") { allowed }
        val before = state.value
        revokeBeforeTransform = true
        writeQuickSlotPackage(ds, QuickLaunchSlot.NAV, "other") { allowed }
        assertEquals(before, state.value)
        allowed = true
        writeQuickSlotFullscreen(ds, QuickLaunchSlot.NAV, true) { allowed }
        assertEquals(before, state.value)
        allowed = true
        assertFalse(resetQuickAppsInDataStore(ds) { allowed })
        assertEquals(before, state.value)
        revokeBeforeTransform = false
        allowed = true
        assertTrue(resetQuickAppsInDataStore(ds) { allowed })
        assertNull(readPersistedCam360AndQuickPrefs(ds).quickApps.navPkg)
    }

    @Test
    fun queuedSelectionFocusLossAndRegainCannotWriteUnderSameParkEpoch() = runTest {
        val state = MutableStateFlow(emptyPreferences())
        val epoch = HomeEditEpoch(1, 0, 0, 0, 1)
        var windowEpoch: Long? = 1
        val permit = HomeEditPermit(epoch)
        assertTrue(permit.submit(epoch, HomeEditFocus(1) { windowEpoch }))
        val ds = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = state
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                // DataStore was busy before it admitted our transformation.
                windowEpoch = null
                windowEpoch = 3
                return transform(state.value).also { state.value = it }
            }
        }
        writeQuickSlotPackage(ds, QuickLaunchSlot.NAV, "com.waze") { permit.admitWrite(epoch) }
        assertNull(readPersistedCam360AndQuickPrefs(ds).quickApps.navPkg)
    }

    @Test
    fun returnHomeAfterBootDefaultsTrueAndPersistsCleanly() = runTest {
        val state = MutableStateFlow(emptyPreferences())
        val ds = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = state
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                val updated = transform(state.value)
                state.value = updated
                return updated
            }
        }

        assertTrue(readPersistedCam360AndQuickPrefs(ds).returnHomeAfterBootEnabled)
        writeReturnHomeAfterBootEnabled(ds, false)
        assertFalse(readPersistedCam360AndQuickPrefs(ds).returnHomeAfterBootEnabled)
        writeReturnHomeAfterBootEnabled(ds, true)
        assertTrue(readPersistedCam360AndQuickPrefs(ds).returnHomeAfterBootEnabled)
    }

    @Test
    fun upgradeSanitizeWipesLegacyFullscreenPaneAppsInsteadOfAutoRestoring() = runTest {
        val keyPaneApp = stringPreferencesKey("pane_app")
        val keyActiveSlot = stringPreferencesKey("active_pane_slot")
        val keyLeftApp = stringPreferencesKey("left_pane_app")
        val keyRightApp = stringPreferencesKey("right_pane_app")

        // Simulate upgrade from older APK where ivicar.cn.ivicaravm & com.hcn.autoeq were saved in pane slots.
        val state = MutableStateFlow(
            preferencesOf(
                keyActiveSlot to PaneSlot.LEFT.name,
                keyPaneApp to "ivicar.cn.ivicaravm/ivicar.cn.ivicaravm.MainActivity",
                keyLeftApp to "com.hcn.autoeq/com.hcn.autoeq.MainActivity",
                keyRightApp to "com.google.android.youtube/com.google.android.youtube.HomeActivity",
            ),
        )
        val ds = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = state
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                val updated = transform(state.value)
                state.value = updated
                return updated
            }
        }

        val sanitized = sanitizePersistedPaneState(ds)
        assertNull("ivicar must be wiped from activeApp", sanitized.activeApp)
        assertNull("ivicar slot must be wiped", sanitized.activeSlot)
        assertNull("com.hcn.autoeq must be wiped from leftApp", sanitized.leftApp)
        assertEquals(
            "normal floating app in rightApp must be preserved",
            "com.google.android.youtube/com.google.android.youtube.HomeActivity",
            sanitized.rightApp,
        )

        // Underlying DataStore keys must also be removed persistently.
        val reread = readPersistedPaneState(ds)
        assertNull(reread.activeApp)
        assertNull(reread.activeSlot)
        assertNull(reread.leftApp)

        // Writing a blocked package (com.hcn.autoeq, com.hcn.autosetting, com.termux, or user fullscreen app)
        // must NEVER persist into active/left/right pane slots.
        writeActivePaneState(
            dataStore = ds,
            slot = PaneSlot.LEFT,
            flattenedComponent = "com.hcn.autoeq/com.hcn.autoeq.MainActivity",
        )
        assertNull(readPersistedPaneState(ds).activeApp)
        assertNull(readPersistedPaneState(ds).leftApp)

        writeActivePaneState(
            dataStore = ds,
            slot = PaneSlot.LEFT,
            flattenedComponent = "com.waze/com.waze.FreeMapAppActivity",
            extraFullscreenPackages = setOf("com.waze"),
        )
        assertNull(readPersistedPaneState(ds).activeApp)
        assertNull(readPersistedPaneState(ds).leftApp)

        // Normal floating apps still persist cleanly.
        writeActivePaneState(
            dataStore = ds,
            slot = PaneSlot.LEFT,
            flattenedComponent = "com.google.android.apps.maps/com.google.android.maps.MapsActivity",
        )
        val normal = readPersistedPaneState(ds)
        assertEquals(PaneSlot.LEFT, normal.activeSlot)
        assertEquals("com.google.android.apps.maps/com.google.android.maps.MapsActivity", normal.activeApp)
        assertEquals("com.google.android.apps.maps/com.google.android.maps.MapsActivity", normal.leftApp)
    }
}
