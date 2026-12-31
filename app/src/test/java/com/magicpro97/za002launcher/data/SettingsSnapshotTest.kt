package com.magicpro97.za002launcher.data

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import com.magicpro97.za002launcher.data.pane.PersistedPaneState
import com.magicpro97.za002launcher.domain.carmodel.ImportedModel
import com.magicpro97.za002launcher.domain.pane.PaneLaunchMode
import com.magicpro97.za002launcher.domain.pane.PaneSlot
import com.magicpro97.za002launcher.domain.quickapps.QuickAppsConfig
import com.magicpro97.za002launcher.domain.quickapps.QuickLaunchSlot
import com.magicpro97.za002launcher.data.camera.mapKeys
import com.magicpro97.za002launcher.data.camera.readPersistedQuadCameraPrefs
import com.magicpro97.za002launcher.domain.camera.AdasViewMode
import com.magicpro97.za002launcher.domain.camera.BodyLine
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.CameraQuadrant
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.QuadTileCalibration
import com.magicpro97.za002launcher.domain.camera.QuadTileInset
import com.magicpro97.za002launcher.domain.camera.RearCameraTrim
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.magicpro97.za002launcher.domain.CAR_MODELS
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every key the owner's car has on disk, spelled out here on purpose. The process-wide DataStore is
 * created once, so this is one test: read what an old install left, then write and read it back.
 */
class SettingsSnapshotTest {
    private val stored = mutableMapOf<String, Any>(
        "night_mode" to "NIGHT", "show_media" to false, "show_calendar" to false, "model_id" to "m1",
        "imported_models" to "m1\tWGU", "car_color" to "red", "plate" to "30A-123.45", "show_bubble" to false,
        "bubble_x" to 0.25f, "bubble_y" to 0.75f, "adas_view_mode" to "SIMULATION", "adas_audio_alert" to false,
        "pane_app" to "a.b/.C", "target_pane" to "RIGHT", "active_pane_slot" to "RIGHT", "left_pane_app" to "d.e/.F",
        "right_pane_app" to "a.b/.C", "last_restore_attempt_ms" to 11L, "last_restore_success_ms" to 12L,
        "capture_enabled" to true, "adas_camera_feed_mode" to "SINGLE_FULL", "adas_camera_angle" to "LEFT",
        "adas_custom_quad_order" to "3:2:1:0", "adas_custom_quad_rotations" to "90:0:180:270", "adas_custom_quad_flips" to "1:0:2:3",
        "adas_surround_enabled" to false, "adas_body_line_REAR" to "42:72:88:75:90:78:45",
        "rear_pan_x" to 0.1f, "rear_pan_y" to -0.1f, "rear_roll_deg" to 3f,
        "adas_quad_tile_inset_2" to "1:2:3:4", "quad_tile_LEFT_scale" to 1.5f, "quad_tile_LEFT_rot" to -4f,
        "quad_tile_LEFT_dx" to 0.1f, "quad_tile_LEFT_dy" to -0.2f,
        "turn_signal_cam_enabled" to false, "turn_camera_dvr_layout" to true, "replace_stock_360_enabled" to false,
        "auto_360_on_hazard" to false, "auto_360_on_reverse" to false, "return_home_after_boot_enabled" to false,
        "quick_slot_nav_pkg" to "p.nav", "quick_slot_media1_pkg" to "p.media", "quick_slot_browser_pkg" to "p.browser",
        "quick_slot_audio_pkg" to "p.audio", "quick_slot_voice_pkg" to "p.voice", "quick_slot_radio_pkg" to "p.radio",
        "quick_slot_fullscreen_slots" to "NAV,RADIO",
    )

    private inline fun <reified T> fake(crossinline call: (Any, String, Array<Any?>) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { self, method, args -> call(self, method.name, args ?: emptyArray()) } as T

    private val dir = Files.createTempDirectory("settings").toFile()
    private val context = object : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = dir
        override fun getPackageName() = "test"
        override fun getApplicationInfo() = android.content.pm.ApplicationInfo().apply { dataDir = dir.path }
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
            val values = if (name == "car") stored else mutableMapOf()
            return fake { _, method, args ->
                when (method) {
                    "getAll" -> values.toMap()
                    "contains" -> args[0] in values
                    "edit" -> fake<SharedPreferences.Editor> { self, call, keys ->
                        when (call) {
                            "remove" -> self.also { values.remove(keys[0]) }
                            "clear" -> self.also { values.clear() }
                            else -> true
                        }
                    }
                    else -> values[args[0]] ?: args[1]
                }
            }
        }
    }

    @Test fun anOldInstallKeepsEverySettingAndWritesTheSameKeys() = runBlocking {
        File(dir, "models").mkdirs()
        File(dir, "models/m1.img").writeText("x")
        val keys = stored.size
        val repo = DefaultCarPrefsRepository(context, Dispatchers.Unconfined)
        val old = CarPreferences(
            nightMode = NightMode.NIGHT, showMedia = false, showCalendar = false, carModelId = "m1",
            importedModels = listOf(ImportedModel("m1", "Xe")), carColorId = "red", plate = "30A-123.45", showBubble = false,
            bubbleX = 0.25f, bubbleY = 0.75f, paneApp = "a.b/.C", targetPane = PaneLaunchMode.RIGHT, activePaneSlot = PaneSlot.RIGHT,
            leftPaneApp = "d.e/.F", rightPaneApp = "a.b/.C", adasEnabled = true, adasViewMode = AdasViewMode.SIMULATION,
            adasAudioAlert = false, adasCameraFeedMode = CameraFeedMode.SINGLE_FULL,
            cameraMap = CameraMap.from(listOf(3, 2, 1, 0), listOf(90, 0, 180, 270), listOf(1, 0, 2, 3)),
            bodyLines = mapOf(CameraViewAngle.REAR to BodyLine(listOf(42, 72, 88, 75, 90, 78, 45))),
            quadTileInsets = mapOf(CameraQuadrant.BOTTOM_LEFT to QuadTileInset(1, 2, 3, 4)),
            quadTileCalibrations = QuadTileCalibration.defaults + (CameraViewAngle.LEFT to QuadTileCalibration(1.5f, -4f, 0.1f, -0.2f)),
            adasCameraAngle = CameraViewAngle.LEFT, adasSurroundEnabled = false, turnSignalCamEnabled = false, turnCameraDvrLayout = true,
            replaceStock360Enabled = false, autoOpen360OnHazard = false, autoOpen360OnReverse = false, returnHomeAfterBootEnabled = false,
            quickApps = QuickAppsConfig(
                "p.nav", "p.media", "p.browser", "p.audio", "p.voice", "p.radio", setOf(QuickLaunchSlot.NAV, QuickLaunchSlot.RADIO),
            ),
            rearTrim = RearCameraTrim.of(0.1f, -0.1f, 3f),
        )
        assertEquals(old, repo.preferences.first())
        assertEquals(
            PersistedPaneState(PaneLaunchMode.RIGHT, PaneSlot.RIGHT, "a.b/.C", "d.e/.F", "a.b/.C", 11L, 12L), repo.getPersistedPane(),
        )
        assertTrue(context.readPersistedAdasEnabled())
        assertEquals(false, context.readPersistedReturnHomeAfterBootEnabled())
        assertEquals(old.cameraMap, context.readPersistedQuadCameraPrefs().cameraMap)
        assertTrue("$keys old keys were taken over", stored.isEmpty())

        // DataStore cannot replace its file twice on Windows, so the writes go to a store in memory.
        val memory = MutableStateFlow(migrated(repo))
        DefaultCarPrefsRepository::class.java.getDeclaredField("dataStore").apply { isAccessible = true }.set(
            repo,
            object : DataStore<Preferences> {
                override val data = memory
                override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(memory.value).also { memory.value = it }
            },
        )
        repo.setNightMode(NightMode.DAY); repo.setShowMedia(true); repo.setPlate("51F"); repo.setCarColor("blue")
        repo.setCarModel("m1"); repo.setShowBubble(true); repo.setBubblePosition(0.5f, 0.5f) { true }; repo.setTargetPane(PaneLaunchMode.LEFT)
        repo.setActivePane(PaneSlot.LEFT, "g.h/.I", null); repo.recordPaneRestoreAttempt(21); repo.recordPaneRestoreSuccess(22)
        repo.setAdasEnabled(false); repo.setAdasViewMode(AdasViewMode.AR); repo.setAdasAudioAlert(true); repo.setLeadReminder(false); repo.setAdasCameraFeedMode(CameraFeedMode.QUAD_2X2)
        repo.setBodyLine(CameraViewAngle.REAR, null); repo.setQuadTileInset(CameraQuadrant.BOTTOM_LEFT, QuadTileInset.NONE)
        repo.resetQuadTileCalibrations(); repo.resetCameraMap(); repo.setAdasCameraAngle(CameraViewAngle.REAR); repo.setAdasSurroundEnabled(true)
        repo.setTurnSignalCamEnabled(true); repo.confirmTurnCameraLayout(false) { true }; repo.setReplaceStock360Enabled(true)
        repo.setAutoOpen360OnHazard(true); repo.setAutoOpen360OnReverse(true); repo.setReturnHomeAfterBootEnabled(true)
        repo.setRearCameraTrim(RearCameraTrim.ZERO); repo.setQuickSlotPackage(QuickLaunchSlot.NAV, " q.nav ") { true }; repo.setQuickSlotFullscreen(QuickLaunchSlot.NAV, false) { true }
        repo.setShowCalendar(true); repo.deleteImportedModel(ImportedModel("m1", "Xe"))
        val expected = mapOf<String, Any>(
            "night_mode" to "DAY", "show_media" to true, "show_calendar" to true, "model_id" to CAR_MODELS.first().id,
            "imported_models" to "", "car_color" to "blue", "plate" to "51F", "show_bubble" to true,
            "bubble_x" to 0.5f, "bubble_y" to 0.5f, "adas_view_mode" to "AR", "adas_audio_alert" to true, "lead_reminder_enabled" to false,
            "pane_app" to "g.h/.I", "target_pane" to "LEFT", "active_pane_slot" to "LEFT", "left_pane_app" to "g.h/.I",
            "right_pane_app" to "a.b/.C", "last_restore_attempt_ms" to 21L, "last_restore_success_ms" to 22L,
            "capture_enabled" to false, "adas_camera_feed_mode" to "QUAD_2X2", "adas_camera_angle" to "REAR",
            "adas_surround_enabled" to true, "rear_pan_x" to 0f, "rear_pan_y" to 0f, "rear_roll_deg" to 0f,
            "turn_signal_cam_enabled" to true, "turn_camera_dvr_layout" to false, "replace_stock_360_enabled" to true,
            "auto_360_on_hazard" to true, "auto_360_on_reverse" to true, "return_home_after_boot_enabled" to true,
            "quick_slot_nav_pkg" to "q.nav", "quick_slot_media1_pkg" to "p.media", "quick_slot_browser_pkg" to "p.browser",
            "quick_slot_audio_pkg" to "p.audio", "quick_slot_voice_pkg" to "p.voice", "quick_slot_radio_pkg" to "p.radio",
            "quick_slot_fullscreen_slots" to "RADIO",
        )
        assertEquals(expected.toSortedMap(), memory.value.asMap().mapKeys { it.key.name }.toSortedMap())
    }

    @Suppress("UNCHECKED_CAST")
    private suspend fun migrated(repo: DefaultCarPrefsRepository): Preferences =
        (DefaultCarPrefsRepository::class.java.getDeclaredField("dataStore").apply { isAccessible = true }.get(repo) as DataStore<Preferences>).data.first()
}
