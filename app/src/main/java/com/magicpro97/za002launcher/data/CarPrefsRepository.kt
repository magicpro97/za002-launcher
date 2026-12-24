package com.magicpro97.za002launcher.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.magicpro97.za002launcher.domain.CAR_MODELS
import com.magicpro97.za002launcher.domain.CarColor
import com.magicpro97.za002launcher.domain.DEFAULT_PLATE
import com.magicpro97.za002launcher.ImportedModel
import com.magicpro97.za002launcher.PaneLaunchMode
import com.magicpro97.za002launcher.PaneSlot
import com.magicpro97.za002launcher.QuickAppsConfig
import com.magicpro97.za002launcher.QuickLaunchSlot
import com.magicpro97.za002launcher.domain.carColor
import com.magicpro97.za002launcher.domain.clampBubble
import com.magicpro97.za002launcher.decodeImportedModels
import com.magicpro97.za002launcher.domain.camera.AdasViewMode
import com.magicpro97.za002launcher.domain.camera.CameraFeedMode
import com.magicpro97.za002launcher.domain.camera.CameraMap
import com.magicpro97.za002launcher.domain.camera.CameraQuadrant
import com.magicpro97.za002launcher.domain.camera.QuadTileCalibration
import com.magicpro97.za002launcher.domain.camera.QuadTileField
import com.magicpro97.za002launcher.domain.camera.BodyLine
import com.magicpro97.za002launcher.domain.camera.QuadTileInset
import com.magicpro97.za002launcher.domain.camera.CameraViewAngle
import com.magicpro97.za002launcher.domain.camera.encodeQuadFlips
import com.magicpro97.za002launcher.domain.camera.encodeQuadOrder
import com.magicpro97.za002launcher.domain.camera.encodeQuadRotations
import com.magicpro97.za002launcher.domain.camera.normalizeQuadRotation
import com.magicpro97.za002launcher.domain.camera.parseQuadFlipsOrNull
import com.magicpro97.za002launcher.domain.camera.parseQuadOrderOrNull
import com.magicpro97.za002launcher.domain.camera.parseQuadRotationsOrNull
import com.magicpro97.za002launcher.encodeFullscreenQuickSlots
import com.magicpro97.za002launcher.encodeImportedModels
import com.magicpro97.za002launcher.importedFile
import com.magicpro97.za002launcher.importedFileName
import com.magicpro97.za002launcher.inSampleSizeFor
import com.magicpro97.za002launcher.isAutoRestoreBlockedPackage
import com.magicpro97.za002launcher.modelSizeOk
import com.magicpro97.za002launcher.parseFullscreenQuickSlots
import com.magicpro97.za002launcher.parsePaneLaunchMode
import com.magicpro97.za002launcher.resolveModelId
import com.magicpro97.za002launcher.domain.sanitizePlate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import com.magicpro97.za002launcher.domain.camera.RearCameraTrim
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

/** Persisted user preferences for widgets, car pane, ADAS, and remembered floating apps. */
data class CarPreferences(
    val nightMode: NightMode = NightMode.AUTO,
    val showMedia: Boolean = true,
    val showCalendar: Boolean = true,
    val carModelId: String = CAR_MODELS.first().id,
    val importedModels: List<ImportedModel> = emptyList(),
    val carColorId: String = CarColor.YELLOW.id,
    val plate: String = DEFAULT_PLATE,
    val showBubble: Boolean = true,
    val bubbleX: Float = DEFAULT_BUBBLE_X,
    val bubbleY: Float = DEFAULT_BUBBLE_Y,
    val paneApp: String? = null,
    val targetPane: PaneLaunchMode = PaneLaunchMode.LEFT,
    val activePaneSlot: PaneSlot? = null,
    val leftPaneApp: String? = null,
    val rightPaneApp: String? = null,
    val adasEnabled: Boolean = false,
    val adasViewMode: AdasViewMode = AdasViewMode.AR,
    val adasAudioAlert: Boolean = true,
    val adasCameraFeedMode: CameraFeedMode = CameraFeedMode.QUAD_2X2,
    val cameraMap: CameraMap = CameraMap.DEFAULT,
    val bodyLines: Map<CameraViewAngle, BodyLine> = emptyMap(),
    val quadTileInsets: Map<CameraQuadrant, QuadTileInset> = emptyMap(),
    val quadTileCalibrations: Map<CameraViewAngle, QuadTileCalibration> = QuadTileCalibration.defaults,
    val adasCameraAngle: CameraViewAngle = CameraViewAngle.FRONT,
    val adasSurroundEnabled: Boolean = true,
    val turnSignalCamEnabled: Boolean = true,
    val turnCameraDvrLayout: Boolean = false,
    val replaceStock360Enabled: Boolean = true,
    val autoOpen360OnHazard: Boolean = true,
    val autoOpen360OnReverse: Boolean = true,
    val returnHomeAfterBootEnabled: Boolean = true,
    val quickApps: QuickAppsConfig = QuickAppsConfig(),
    val rearTrim: RearCameraTrim = RearCameraTrim.ZERO,
)

private val rearPanX = floatPreferencesKey("rear_pan_x")
private val rearPanY = floatPreferencesKey("rear_pan_y")
private val rearRollDeg = floatPreferencesKey("rear_roll_deg")

internal fun Preferences.readRearCameraTrim() = RearCameraTrim.of(this[rearPanX] ?: 0f, this[rearPanY] ?: 0f, this[rearRollDeg] ?: 0f)

internal fun MutablePreferences.putRearCameraTrim(trim: RearCameraTrim) {
    this[rearPanX] = trim.panX
    this[rearPanY] = trim.panY
    this[rearRollDeg] = trim.rollDeg
}

/** Snapshot of persisted quad-camera preferences used on service cold/sticky restart. */
internal data class PersistedQuadCameraPrefs(
    val feedMode: CameraFeedMode = CameraFeedMode.QUAD_2X2,
    val cameraMap: CameraMap = CameraMap.DEFAULT,
    val bodyLines: Map<CameraViewAngle, BodyLine> = emptyMap(),
    val viewAngle: CameraViewAngle = CameraViewAngle.FRONT,
    val surroundEnabled: Boolean = true,
)

/** Snapshot of persisted floating-pane state + crash-loop timestamps restored on cold start. */
data class PersistedPaneState(
    val targetPane: PaneLaunchMode = PaneLaunchMode.LEFT,
    val activeSlot: PaneSlot? = null,
    val activeApp: String? = null,
    val leftApp: String? = null,
    val rightApp: String? = null,
    val lastRestoreAttemptMs: Long = 0L,
    val lastRestoreSuccessMs: Long = 0L,
)

internal const val BUBBLE_SIZE_DP = 56
internal const val DEFAULT_BUBBLE_X = 1524f
internal const val DEFAULT_BUBBLE_Y = 650f

/** If the previous cold-start pane restore crashed within 15 s (before confirming), abort restore. */
internal const val PANE_RESTORE_CRASH_WINDOW_MS = 15_000L

/**
 * Pure crash-loop guard for cold-start floating-pane restoration:
 * returns `false` when a previous restore attempt was started within [windowMs] and never reached
 * stability confirmation (`lastSuccessMs < lastAttemptMs`).
 */
internal fun shouldAttemptPaneRestore(
    lastAttemptMs: Long,
    lastSuccessMs: Long,
    nowMs: Long,
    windowMs: Long = PANE_RESTORE_CRASH_WINDOW_MS,
): Boolean {
    if (lastAttemptMs <= 0L) return true
    if (lastSuccessMs >= lastAttemptMs) return true
    val elapsed = nowMs - lastAttemptMs
    // Guard against clock jump backwards after RTC loss on cold boot: treat negative elapsed as safe.
    if (elapsed < 0L) return true
    return elapsed >= windowMs
}

interface CarPrefsRepository {
    val preferences: Flow<CarPreferences>

    suspend fun setNightMode(mode: NightMode)

    suspend fun getPaneApp(): String?
    suspend fun setPaneApp(flattenedComponent: String?)
    suspend fun getPersistedPane(): PersistedPaneState
    suspend fun recordPaneRestoreAttempt(nowMs: Long)
    suspend fun recordPaneRestoreSuccess(nowMs: Long)
    suspend fun setTargetPane(mode: PaneLaunchMode)
    suspend fun setActivePane(
        slot: PaneSlot?,
        flattenedComponent: String?,
        syncedTargetPane: PaneLaunchMode? = null,
    )
    suspend fun setAdasEnabled(enabled: Boolean)
    suspend fun isAdasEnabled(): Boolean
    suspend fun setAdasViewMode(mode: AdasViewMode)
    suspend fun setAdasAudioAlert(enabled: Boolean)
    suspend fun setAdasCameraFeedMode(mode: CameraFeedMode)
    suspend fun setBodyLine(angle: CameraViewAngle, line: BodyLine?)
    suspend fun setQuadTileInset(quadrant: CameraQuadrant, inset: QuadTileInset)
    suspend fun updateQuadTileCalibration(angle: CameraViewAngle, update: (QuadTileCalibration) -> QuadTileCalibration)
    suspend fun resetQuadTileCalibrations()
    suspend fun setCameraSlot(
        angle: CameraViewAngle,
        quadrant: Int,
        rotationDeg: Int,
        flipX: Boolean? = null,
        flipY: Boolean? = null,
    )
    suspend fun rotateCamera(angle: CameraViewAngle, deltaDeg: Int)
    suspend fun setRearCameraTrim(trim: RearCameraTrim)
    suspend fun toggleCameraFlipX(angle: CameraViewAngle)
    suspend fun toggleCameraFlipY(angle: CameraViewAngle)
    suspend fun swapCameraSlots(a: CameraViewAngle, b: CameraViewAngle)
    suspend fun resetCameraMap(sidesOnly: Boolean = false)
    suspend fun setAdasCameraAngle(angle: CameraViewAngle)
    suspend fun setAdasSurroundEnabled(enabled: Boolean)
    suspend fun setTurnSignalCamEnabled(enabled: Boolean)
    suspend fun confirmTurnCameraLayout(dvr: Boolean, canSave: () -> Boolean)
    suspend fun setReplaceStock360Enabled(enabled: Boolean)
    suspend fun setAutoOpen360OnHazard(enabled: Boolean)
    suspend fun setAutoOpen360OnReverse(enabled: Boolean)
    suspend fun setReturnHomeAfterBootEnabled(enabled: Boolean)
    suspend fun setQuickSlotPackage(slot: QuickLaunchSlot, packageName: String?)
    suspend fun setQuickSlotFullscreen(slot: QuickLaunchSlot, fullscreen: Boolean)
    suspend fun resetQuickApps()
    suspend fun setShowMedia(shown: Boolean)
    suspend fun setShowCalendar(shown: Boolean)
    suspend fun setCarModel(id: String)
    suspend fun setCarColor(id: String)
    suspend fun setPlate(raw: String)
    suspend fun setShowBubble(shown: Boolean)
    suspend fun setBubblePosition(x: Float, y: Float)
    suspend fun importModel(uri: Uri): Result<ImportedModel>
    suspend fun deleteImportedModel(model: ImportedModel)
    fun modelFile(model: ImportedModel): File
    suspend fun decodeModelBitmap(file: File): Bitmap?
}

private const val PREFS_LOG = "Za002Prefs"
private val KEY_NIGHT_MODE = stringPreferencesKey("night_mode")

private val KEY_ADAS_ENABLED_SHARED = booleanPreferencesKey("capture_enabled")
private val KEY_ADAS_CAMERA_FEED_MODE_SHARED = stringPreferencesKey("adas_camera_feed_mode")
private val KEY_ADAS_CUSTOM_QUAD_ORDER_SHARED = stringPreferencesKey("adas_custom_quad_order")
private val KEY_ADAS_CUSTOM_QUAD_ROTATIONS_SHARED = stringPreferencesKey("adas_custom_quad_rotations")
private val KEY_ADAS_CUSTOM_QUAD_FLIPS_SHARED = stringPreferencesKey("adas_custom_quad_flips")
private val KEY_ADAS_CAMERA_ANGLE_SHARED = stringPreferencesKey("adas_camera_angle")
private val KEY_ADAS_SURROUND_ENABLED_SHARED = booleanPreferencesKey("adas_surround_enabled")

internal fun parseCameraFeedMode(raw: String?): CameraFeedMode = when (raw) {
    CameraFeedMode.SINGLE_FULL.name -> CameraFeedMode.SINGLE_FULL
    else -> CameraFeedMode.QUAD_2X2
}

internal fun parseCameraQuadrantOrNull(raw: String?): CameraQuadrant? = when (raw) {
    CameraQuadrant.TOP_LEFT.name -> CameraQuadrant.TOP_LEFT
    CameraQuadrant.TOP_RIGHT.name -> CameraQuadrant.TOP_RIGHT
    CameraQuadrant.BOTTOM_LEFT.name -> CameraQuadrant.BOTTOM_LEFT
    CameraQuadrant.BOTTOM_RIGHT.name -> CameraQuadrant.BOTTOM_RIGHT
    else -> null
}

internal fun parseCameraViewAngle(raw: String?): CameraViewAngle = when (raw) {
    CameraViewAngle.REAR.name -> CameraViewAngle.REAR
    CameraViewAngle.LEFT.name -> CameraViewAngle.LEFT
    CameraViewAngle.RIGHT.name -> CameraViewAngle.RIGHT
    CameraViewAngle.ALL_4.name -> CameraViewAngle.ALL_4
    else -> CameraViewAngle.FRONT
}

private val bodyKeys = BodyLine.samples.keys.associateWith { stringPreferencesKey("adas_body_line_${it.name}") }

internal fun Preferences.readBodyLines() = bodyKeys.mapNotNull { (angle, key) ->
    this[key]?.let(BodyLine::decode)?.let { angle to it }
}.toMap()

internal fun MutablePreferences.writeBodyLine(angle: CameraViewAngle, line: BodyLine?) {
    val key = bodyKeys.getValue(angle)
    if (line == null) remove(key) else this[key] = line.encode()
}

private val cameraStringPrefs = mapOf<Preferences.Key<String>, (String) -> Boolean>(
    KEY_ADAS_CAMERA_FEED_MODE_SHARED to { value -> CameraFeedMode.entries.any { it.name == value } },
    KEY_ADAS_CAMERA_ANGLE_SHARED to { value -> CameraViewAngle.entries.any { it.name == value } },
) + bodyKeys.values.associateWith { { value: String -> BodyLine.decode(value) != null } }

private val mapKeys = listOf(
    KEY_ADAS_CUSTOM_QUAD_ORDER_SHARED,
    KEY_ADAS_CUSTOM_QUAD_ROTATIONS_SHARED,
    KEY_ADAS_CUSTOM_QUAD_FLIPS_SHARED,
)
private val legacyFront = stringPreferencesKey("adas_front_quadrant")
private val legacySides = listOf("left", "right").map { side ->
    intPreferencesKey("turn_signal_${side}_cam_index") to intPreferencesKey("turn_signal_${side}_rotation")
}
private val legacyCameraKeys = listOf(legacyFront) + legacySides.flatMap { listOf(it.first, it.second) }

// One-time cleanup keys from pre-unification build (ae82fe9); never written or exported.
private const val LEGACY_TILE_PREFIX = "quad_tile_"
private const val LEGACY_ROT_SUFFIX = "_base_rot"
private const val LEGACY_MIRROR_X_SUFFIX = "_flipx"
private const val LEGACY_MIRROR_Y_SUFFIX = "_flipy"
private val legacyTileRotKeys = QuadTileCalibration.slots.associateWith { angle ->
    intPreferencesKey("$LEGACY_TILE_PREFIX${angle.name}$LEGACY_ROT_SUFFIX")
}
private val legacyTileMirrorXKeys = QuadTileCalibration.slots.associateWith { angle ->
    booleanPreferencesKey("$LEGACY_TILE_PREFIX${angle.name}$LEGACY_MIRROR_X_SUFFIX")
}
private val legacyTileMirrorYKeys = QuadTileCalibration.slots.associateWith { angle ->
    booleanPreferencesKey("$LEGACY_TILE_PREFIX${angle.name}$LEGACY_MIRROR_Y_SUFFIX")
}
private val legacyOrientationKeys: List<Preferences.Key<*>> =
    legacyTileRotKeys.values.toList() + legacyTileMirrorXKeys.values.toList() + legacyTileMirrorYKeys.values.toList()

internal fun Preferences.readCameraMap(): CameraMap = decodeCameraMap(asMap()::get)

private fun decodeCameraMap(get: (Preferences.Key<*>) -> Any?): CameraMap = CameraMap.from(
    parseQuadOrderOrNull(get(KEY_ADAS_CUSTOM_QUAD_ORDER_SHARED) as? String),
    parseQuadRotationsOrNull(get(KEY_ADAS_CUSTOM_QUAD_ROTATIONS_SHARED) as? String),
    parseQuadFlipsOrNull(get(KEY_ADAS_CUSTOM_QUAD_FLIPS_SHARED) as? String),
)

private fun decodeLegacyCameraMap(get: (Preferences.Key<*>) -> Any?): CameraMap {
    val (left, right) = legacySides.map { (index, rotation) -> get(index) as? Int to (get(rotation) as? Int) }
    // The old front selector only applied in the absence of a custom order.
    val front = if (get(KEY_ADAS_CUSTOM_QUAD_ORDER_SHARED) == null && get(KEY_ADAS_CUSTOM_QUAD_ROTATIONS_SHARED) == null) {
        parseCameraQuadrantOrNull(get(legacyFront) as? String)
    } else null
    return decodeCameraMap(get).withLegacyOverrides(front, left, right)
}

private fun mergeLegacyOrientationKeys(base: CameraMap, get: (Preferences.Key<*>) -> Any?): CameraMap {
    var result = base
    for (angle in CameraMap.angles) {
        val extraRot = (get(legacyTileRotKeys.getValue(angle)) as? Number)?.toInt() ?: 0
        val extraFlipX = (get(legacyTileMirrorXKeys.getValue(angle)) as? Boolean) ?: false
        val extraFlipY = (get(legacyTileMirrorYKeys.getValue(angle)) as? Boolean) ?: false
        if (extraRot != 0 || extraFlipX || extraFlipY) {
            val cur = result.slot(angle)
            result = result.withSlot(
                angle = angle,
                quadrant = cur.quadrant,
                rotationDeg = normalizeQuadRotation(cur.rotationDeg + extraRot),
                flipX = cur.flipX || extraFlipX,
                flipY = cur.flipY || extraFlipY,
            )
        }
    }
    return result
}

internal fun MutablePreferences.writeCameraMap(map: CameraMap) {
    if (map == CameraMap.DEFAULT) {
        mapKeys.forEach { remove(it) }
    } else {
        this[KEY_ADAS_CUSTOM_QUAD_ORDER_SHARED] = encodeQuadOrder(map.order())
        this[KEY_ADAS_CUSTOM_QUAD_ROTATIONS_SHARED] = encodeQuadRotations(map.rotations())
        val flips = map.flips()
        if (flips.all { it == 0 }) {
            remove(KEY_ADAS_CUSTOM_QUAD_FLIPS_SHARED)
        } else {
            this[KEY_ADAS_CUSTOM_QUAD_FLIPS_SHARED] = encodeQuadFlips(flips)
        }
    }
}

internal suspend fun DataStore<Preferences>.setCameraSlot(
    angle: CameraViewAngle,
    quadrant: Int,
    rotationDeg: Int,
    flipX: Boolean? = null,
    flipY: Boolean? = null,
) {
    edit { prefs ->
        val map = prefs.readCameraMap()
        val cur = map.slot(angle)
        prefs.writeCameraMap(map.withSlot(angle, quadrant, rotationDeg, flipX ?: cur.flipX, flipY ?: cur.flipY))
    }
}

internal suspend fun DataStore<Preferences>.rotateCamera(angle: CameraViewAngle, deltaDeg: Int) {
    if (angle == CameraViewAngle.ALL_4) return
    edit { it.writeCameraMap(it.readCameraMap().withRotationStep(angle, deltaDeg)) }
}

internal suspend fun DataStore<Preferences>.toggleCameraFlipX(angle: CameraViewAngle) {
    if (angle == CameraViewAngle.ALL_4) return
    edit { it.writeCameraMap(it.readCameraMap().withFlipXToggled(angle)) }
}

internal suspend fun DataStore<Preferences>.toggleCameraFlipY(angle: CameraViewAngle) {
    if (angle == CameraViewAngle.ALL_4) return
    edit { it.writeCameraMap(it.readCameraMap().withFlipYToggled(angle)) }
}

/**
 * Atomically swaps the camera slot (quadrant + rotation + flips) **and** the tile framing
 * of [a] and [b] in a single DataStore [edit] so the state never goes half-committed.
 * The center tile (`ALL_4`) is never swapped by callers, and [a] == [b] is a no-op.
 */
internal suspend fun DataStore<Preferences>.swapCameraSlots(a: CameraViewAngle, b: CameraViewAngle) {
    if (a == b) return
    edit { it.applyCameraSlotSwap(a, b) }
}

/** Applies [swapCameraSlots] directly on a [MutablePreferences] — testable without DataStore file I/O. */
internal fun MutablePreferences.applyCameraSlotSwap(a: CameraViewAngle, b: CameraViewAngle) {
    if (a == b || a == CameraViewAngle.ALL_4 || b == CameraViewAngle.ALL_4) return
    writeCameraMap(readCameraMap().withSwap(a, b))
    val calibA = readQuadTileCalibration(a)
    val calibB = readQuadTileCalibration(b)
    writeQuadTileCalibration(a, calibB)
    writeQuadTileCalibration(b, calibA)
}

internal object CameraMapMigration : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        legacyCameraKeys.any { it in currentData.asMap() }

    override suspend fun migrate(currentData: Preferences): Preferences = currentData.toMutablePreferences().apply {
        writeCameraMap(decodeLegacyCameraMap(currentData.asMap()::get))
        legacyCameraKeys.forEach { remove(it) }
    }

    override suspend fun cleanUp() = Unit
}

/**
 * One-time migration from ae82fe9: folds legacy per-tile 90° snap rotation and H/V mirror flags
 * into the single canonical [CameraMap] and deletes all 12 legacy orientation keys.
 */
internal object CameraOrientationMigration : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        legacyOrientationKeys.any { it in currentData.asMap() }

    override suspend fun migrate(currentData: Preferences): Preferences = currentData.toMutablePreferences().apply {
        val merged = mergeLegacyOrientationKeys(currentData.readCameraMap(), currentData.asMap()::get)
        writeCameraMap(merged)
        legacyOrientationKeys.forEach { remove(it) }
    }

    override suspend fun cleanUp() = Unit
}

private val quadTileInsetKeys = CameraQuadrant.entries.associateWith {
    stringPreferencesKey("adas_quad_tile_inset_${it.index}")
}

internal fun Preferences.readQuadTileInsets(): Map<CameraQuadrant, QuadTileInset> =
    quadTileInsetKeys.mapNotNull { (quadrant, key) ->
        this[key]?.let(QuadTileInset::decode)?.let { quadrant to it }
    }.toMap()

private val quadTileCalibrationKeys = QuadTileCalibration.slots.associateWith { angle ->
    QuadTileField.entries.associateWith { field -> floatPreferencesKey("quad_tile_${angle.name}_${field.suffix}") }
}

internal fun Preferences.readQuadTileCalibration(angle: CameraViewAngle): QuadTileCalibration {
    val keys = quadTileCalibrationKeys.getValue(angle)
    fun read(field: QuadTileField): Float =
        this[keys.getValue(field)]?.let(field::clamp) ?: field.get(QuadTileCalibration.IDENTITY)
    return QuadTileCalibration(
        read(QuadTileField.SCALE), read(QuadTileField.ROTATION), read(QuadTileField.X), read(QuadTileField.Y),
    )
}

internal fun Preferences.readQuadTileCalibrations(): Map<CameraViewAngle, QuadTileCalibration> =
    QuadTileCalibration.slots.associateWith(::readQuadTileCalibration)

internal fun MutablePreferences.writeQuadTileCalibration(
    angle: CameraViewAngle,
    tile: QuadTileCalibration,
) {
    for ((field, key) in quadTileCalibrationKeys.getValue(angle)) {
        val value = field.clamp(field.get(tile))
        if (value == field.get(QuadTileCalibration.IDENTITY)) remove(key) else this[key] = value
    }
}

internal fun MutablePreferences.clearAllQuadTileCalibrations() {
    for (keys in quadTileCalibrationKeys.values) for (key in keys.values) remove(key)
    for (key in legacyOrientationKeys) remove(key)
}

private val cameraBooleanPrefs by lazy { listOf(KEY_ADAS_SURROUND_ENABLED_SHARED, KEY_TURN_CAMERA_DVR_LAYOUT) }
private const val MAX_CALIBRATION_CHARS = 4096

internal suspend fun Context.exportCameraCalibration(uri: Uri) = withContext(Dispatchers.IO) {
    val json = exportLauncherConfig(launcherDataStore.data.first())
    val output = contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot open $uri")
    output.bufferedWriter().use { it.write(json.toString(2)) }
}

internal fun readNightMode(prefs: Preferences): NightMode =
    parseNightMode(prefs[KEY_NIGHT_MODE]) ?: NightMode.AUTO

internal fun exportLauncherConfig(prefs: Preferences): JSONObject = JSONObject().apply {
    for (key in cameraStringPrefs.keys + mapKeys + cameraBooleanPrefs + quadTileInsetKeys.values) {
        put(key.name, prefs[key] ?: JSONObject.NULL)
    }
    for (keys in quadTileCalibrationKeys.values) for ((field, key) in keys) {
        put(key.name, prefs[key]?.let { field.clamp(it).toDouble() } ?: JSONObject.NULL)
    }
    put(KEY_NIGHT_MODE.name, readNightMode(prefs).name)
}

internal suspend fun Context.importCameraCalibration(uri: Uri): Int = withContext(Dispatchers.IO) {
    val input = contentResolver.openInputStream(uri) ?: throw IOException("Cannot open $uri")
    val json = input.bufferedReader().use { reader ->
        val text = CharArray(MAX_CALIBRATION_CHARS + 1)
        var size = 0
        while (size < text.size) {
            val count = reader.read(text, size, text.size - size)
            if (count < 0) break
            size += count
        }
        require(size <= MAX_CALIBRATION_CHARS) { "Calibration file is too large" }
        JSONObject(String(text, 0, size))
    }
    var restored = 0
    launcherDataStore.edit { restored = applyLauncherConfig(it, json) }
    Log.i(PREFS_LOG, "Launcher configuration imported: $restored settings")
    restored
}

internal fun applyLauncherConfig(prefs: MutablePreferences, json: JSONObject): Int {
    val mode = if (json.has(KEY_NIGHT_MODE.name)) {
        requireNotNull(parseNightMode(json.opt(KEY_NIGHT_MODE.name))) { "Invalid night_mode" }
    } else {
        NightMode.AUTO
    }
    prefs[KEY_NIGHT_MODE] = mode.name
    var restored = 1
    fun <T> restore(key: Preferences.Key<T>, validate: (Any) -> T?) {
        val raw = json.opt(key.name) ?: return
        if (raw === JSONObject.NULL) {
            prefs.remove(key)
        } else {
            prefs[key] = validate(raw) ?: return
        }
        restored++
    }
    cameraStringPrefs.forEach { (key, valid) -> restore(key) { (it as? String)?.takeIf(valid) } }
    val suppliedMapKeys = (mapKeys + legacyCameraKeys).filter { json.has(it.name) }
    val suppliedLegacyOrientKeys = legacyOrientationKeys.filter { json.has(it.name) }
    if (suppliedMapKeys.isNotEmpty() || suppliedLegacyOrientKeys.isNotEmpty()) {
        val jsonGet: (Preferences.Key<*>) -> Any? = { key -> json.opt(key.name).takeUnless { it === JSONObject.NULL } }
        val baseMap = if (suppliedMapKeys.isNotEmpty()) decodeLegacyCameraMap(jsonGet) else prefs.readCameraMap()
        val mergedMap = if (suppliedLegacyOrientKeys.isNotEmpty()) mergeLegacyOrientationKeys(baseMap, jsonGet) else baseMap
        prefs.writeCameraMap(mergedMap)
        legacyOrientationKeys.forEach { prefs.remove(it) }
        restored += suppliedMapKeys.size + suppliedLegacyOrientKeys.size
    }
    for (key in cameraBooleanPrefs) restore(key) { it as? Boolean }
    for (key in quadTileInsetKeys.values) restore(key) {
        (it as? String)?.takeIf { value -> QuadTileInset.decode(value) != null }
    }
    for (keys in quadTileCalibrationKeys.values) for ((field, key) in keys) {
        restore(key) { (it as? Number)?.toFloat()?.let(field::clamp) }
    }
    return restored
}

private val Context.launcherDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "launcher_prefs",
    corruptionHandler = ReplaceFileCorruptionHandler { err ->
        Log.w(PREFS_LOG, "launcher_prefs corrupted (ACC power loss?), resetting cleanly", err)
        emptyPreferences()
    },
    produceMigrations = { context ->
        // Migrate existing SharedPreferences cleanly on upgrade without losing owner settings.
        listOf(
            SharedPreferencesMigration(context, "car"),
            SharedPreferencesMigration(context, "widgets"),
            SharedPreferencesMigration(context, "windows"),
            SharedPreferencesMigration(context, "detect"),
            CameraMapMigration,
            CameraOrientationMigration,
        )
    },
)

/** Reads the authoritative persisted ADAS toggle from DataStore (used by START_STICKY restarts). */
internal suspend fun Context.readPersistedAdasEnabled(): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        applicationContext.launcherDataStore.data
            .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
            .first()[KEY_ADAS_ENABLED_SHARED] ?: false
    }.getOrDefault(false)
}

/** Reads persisted `return_home_after_boot_enabled` toggle on `Dispatchers.IO` (defaults to `true`). */
internal suspend fun Context.readPersistedReturnHomeAfterBootEnabled(): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        applicationContext.launcherDataStore.data
            .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
            .first()[KEY_RETURN_HOME_AFTER_BOOT_ENABLED] ?: true
    }.getOrDefault(true)
}

/** Reads persisted quad-camera routing preferences on `Dispatchers.IO` (used on START_STICKY). */
internal suspend fun Context.readPersistedQuadCameraPrefs(): PersistedQuadCameraPrefs = withContext(Dispatchers.IO) {
    runCatching {
        val p = applicationContext.launcherDataStore.data
            .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
            .first()
        PersistedQuadCameraPrefs(
            feedMode = parseCameraFeedMode(p[KEY_ADAS_CAMERA_FEED_MODE_SHARED]),
            cameraMap = p.readCameraMap(),
            bodyLines = p.readBodyLines(),
            viewAngle = parseCameraViewAngle(p[KEY_ADAS_CAMERA_ANGLE_SHARED]),
            surroundEnabled = p[KEY_ADAS_SURROUND_ENABLED_SHARED] ?: true,
        )
    }.getOrDefault(PersistedQuadCameraPrefs())
}

/** Writes the authoritative persisted ADAS toggle directly to DataStore (for auxiliary activities). */
internal suspend fun Context.writePersistedAdasEnabled(enabled: Boolean) = withContext(Dispatchers.IO) {
    try {
        applicationContext.launcherDataStore.edit { it[KEY_ADAS_ENABLED_SHARED] = enabled }
    } catch (_: Throwable) {
    }
    Unit
}

internal class DefaultCarPrefsRepository(
    context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : CarPrefsRepository {

    private val appContext = context.applicationContext
    private val dataStore = appContext.launcherDataStore

    override val preferences: Flow<CarPreferences> = dataStore.data
        .catch { e ->
            if (e is IOException) emit(emptyPreferences()) else throw e
        }
        .map { p ->
            val dir = modelsDirReadOnly()
            val imports = decodeImportedModels(p[KEY_IMPORTED]).filter { importedFile(dir, it).exists() }
            val quickApps = readQuickAppsFromPreferences(p)
            val extraFullscreen = quickApps.extraFullscreenPackages()
            val rawActiveApp = p[KEY_PANE_APP]
            val activeBlocked = isFlattenedComponentBlockedFromPane(rawActiveApp, extraFullscreen)
            val rawLeftApp = p[KEY_LEFT_PANE_APP]
            val rawRightApp = p[KEY_RIGHT_PANE_APP]
            CarPreferences(
                nightMode = readNightMode(p),
                showMedia = p[KEY_SHOW_MEDIA] ?: true,
                showCalendar = p[KEY_SHOW_CALENDAR] ?: true,
                carModelId = resolveModelId(p[KEY_MODEL], imports),
                importedModels = imports,
                carColorId = carColor(p[KEY_CAR_COLOR].orEmpty()).id,
                plate = p[KEY_PLATE]?.let(::sanitizePlate) ?: DEFAULT_PLATE,
                showBubble = p[KEY_BUBBLE] ?: true,
                bubbleX = p[KEY_BUBBLE_X] ?: DEFAULT_BUBBLE_X,
                bubbleY = p[KEY_BUBBLE_Y] ?: DEFAULT_BUBBLE_Y,
                paneApp = if (activeBlocked) null else rawActiveApp,
                targetPane = parsePaneLaunchMode(p[KEY_TARGET_PANE]),
                activePaneSlot = if (activeBlocked) null else parseSlot(p[KEY_ACTIVE_PANE_SLOT]),
                leftPaneApp = if (isFlattenedComponentBlockedFromPane(rawLeftApp, extraFullscreen)) null else rawLeftApp,
                rightPaneApp = if (isFlattenedComponentBlockedFromPane(rawRightApp, extraFullscreen)) null else rawRightApp,
                adasEnabled = p[KEY_ADAS_ENABLED_SHARED] ?: false,
                adasViewMode = parseAdasViewMode(p[KEY_ADAS_VIEW_MODE]),
                adasAudioAlert = p[KEY_ADAS_AUDIO_ALERT] ?: true,
                adasCameraFeedMode = parseCameraFeedMode(p[KEY_ADAS_CAMERA_FEED_MODE_SHARED]),
                cameraMap = p.readCameraMap(),
                bodyLines = p.readBodyLines(),
                rearTrim = p.readRearCameraTrim(),
                quadTileInsets = p.readQuadTileInsets(),
                quadTileCalibrations = p.readQuadTileCalibrations(),
                adasCameraAngle = parseCameraViewAngle(p[KEY_ADAS_CAMERA_ANGLE_SHARED]),
                adasSurroundEnabled = p[KEY_ADAS_SURROUND_ENABLED_SHARED] ?: true,
                turnSignalCamEnabled = p[KEY_TURN_SIGNAL_CAM_ENABLED] ?: true,
                turnCameraDvrLayout = p[KEY_TURN_CAMERA_DVR_LAYOUT] ?: false,
                replaceStock360Enabled = p[KEY_REPLACE_STOCK_360_ENABLED] ?: true,
                autoOpen360OnHazard = p[KEY_AUTO_360_ON_HAZARD] ?: true,
                autoOpen360OnReverse = p[KEY_AUTO_360_ON_REVERSE] ?: true,
                returnHomeAfterBootEnabled = p[KEY_RETURN_HOME_AFTER_BOOT_ENABLED] ?: true,
                quickApps = quickApps,
            )
        }
        .flowOn(ioDispatcher)

    override suspend fun getPaneApp(): String? = preferences.first().paneApp

    override suspend fun setPaneApp(flattenedComponent: String?) {
        val extraFullscreen = readPersistedCam360AndQuickPrefs(dataStore).quickApps.extraFullscreenPackages()
        dataStore.edit { p ->
            if (flattenedComponent == null || isFlattenedComponentBlockedFromPane(flattenedComponent, extraFullscreen)) {
                p.remove(KEY_PANE_APP)
            } else {
                p[KEY_PANE_APP] = flattenedComponent
            }
        }
    }

    override suspend fun getPersistedPane(): PersistedPaneState = withContext(ioDispatcher) {
        val extraFullscreen = readPersistedCam360AndQuickPrefs(dataStore).quickApps.extraFullscreenPackages()
        sanitizePersistedPaneState(dataStore, extraFullscreen)
    }

    override suspend fun recordPaneRestoreAttempt(nowMs: Long) {
        dataStore.edit { it[KEY_LAST_RESTORE_ATTEMPT_MS] = nowMs }
    }

    override suspend fun recordPaneRestoreSuccess(nowMs: Long) {
        dataStore.edit { it[KEY_LAST_RESTORE_SUCCESS_MS] = nowMs }
    }

    override suspend fun setTargetPane(mode: PaneLaunchMode) {
        writeTargetPaneState(dataStore, mode)
    }

    override suspend fun setActivePane(
        slot: PaneSlot?,
        flattenedComponent: String?,
        syncedTargetPane: PaneLaunchMode?,
    ) {
        val extraFullscreen = readPersistedCam360AndQuickPrefs(dataStore).quickApps.extraFullscreenPackages()
        writeActivePaneState(dataStore, slot, flattenedComponent, syncedTargetPane, extraFullscreen)
    }

    override suspend fun setAdasEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_ADAS_ENABLED_SHARED] = enabled }
    }

    override suspend fun isAdasEnabled(): Boolean = appContext.readPersistedAdasEnabled()

    override suspend fun setAdasViewMode(mode: AdasViewMode) {
        dataStore.edit { it[KEY_ADAS_VIEW_MODE] = mode.name }
    }

    override suspend fun setAdasAudioAlert(enabled: Boolean) {
        dataStore.edit { it[KEY_ADAS_AUDIO_ALERT] = enabled }
    }

    override suspend fun setAdasCameraFeedMode(mode: CameraFeedMode) {
        dataStore.edit { it[KEY_ADAS_CAMERA_FEED_MODE_SHARED] = mode.name }
    }

    override suspend fun setBodyLine(angle: CameraViewAngle, line: BodyLine?) {
        dataStore.edit { it.writeBodyLine(angle, line) }
    }

    override suspend fun setQuadTileInset(quadrant: CameraQuadrant, inset: QuadTileInset) {
        val key = quadTileInsetKeys.getValue(quadrant)
        dataStore.edit { prefs ->
            if (inset == QuadTileInset.NONE) prefs.remove(key) else prefs[key] = inset.encode()
        }
    }

    override suspend fun setCameraSlot(
        angle: CameraViewAngle,
        quadrant: Int,
        rotationDeg: Int,
        flipX: Boolean?,
        flipY: Boolean?,
    ) = dataStore.setCameraSlot(angle, quadrant, rotationDeg, flipX, flipY)

    override suspend fun rotateCamera(angle: CameraViewAngle, deltaDeg: Int) =
        dataStore.rotateCamera(angle, deltaDeg)

    override suspend fun setRearCameraTrim(trim: RearCameraTrim) {
        dataStore.edit { it.putRearCameraTrim(trim) }
    }

    override suspend fun toggleCameraFlipX(angle: CameraViewAngle) =
        dataStore.toggleCameraFlipX(angle)

    override suspend fun toggleCameraFlipY(angle: CameraViewAngle) =
        dataStore.toggleCameraFlipY(angle)

    override suspend fun swapCameraSlots(a: CameraViewAngle, b: CameraViewAngle) =
        dataStore.swapCameraSlots(a, b)

    override suspend fun updateQuadTileCalibration(
        angle: CameraViewAngle,
        update: (QuadTileCalibration) -> QuadTileCalibration,
    ) {
        dataStore.edit { prefs -> prefs.writeQuadTileCalibration(angle, update(prefs.readQuadTileCalibration(angle))) }
    }

    override suspend fun resetQuadTileCalibrations() {
        dataStore.edit { prefs -> prefs.clearAllQuadTileCalibrations() }
    }

    override suspend fun resetCameraMap(sidesOnly: Boolean) {
        dataStore.edit { prefs ->
            val defaults = CameraMap.DEFAULT
            val map = if (sidesOnly) {
                listOf(CameraViewAngle.LEFT, CameraViewAngle.RIGHT).fold(prefs.readCameraMap()) { map, angle ->
                    map.withSlot(
                        angle = angle,
                        quadrant = defaults.quadrantOf(angle),
                        rotationDeg = defaults.rotationOf(angle),
                        flipX = defaults.flipXOf(angle),
                        flipY = defaults.flipYOf(angle),
                    )
                }
            } else defaults
            prefs.writeCameraMap(map)
        }
    }

    override suspend fun setAdasCameraAngle(angle: CameraViewAngle) {
        dataStore.edit { it[KEY_ADAS_CAMERA_ANGLE_SHARED] = angle.name }
    }

    override suspend fun setAdasSurroundEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_ADAS_SURROUND_ENABLED_SHARED] = enabled }
    }

    override suspend fun setTurnSignalCamEnabled(enabled: Boolean) {
        writeTurnSignalCamEnabled(dataStore, enabled)
    }

    override suspend fun confirmTurnCameraLayout(dvr: Boolean, canSave: () -> Boolean) {
        dataStore.edit { prefs ->
            if (canSave()) prefs[KEY_TURN_CAMERA_DVR_LAYOUT] = dvr
        }
    }

    override suspend fun setReplaceStock360Enabled(enabled: Boolean) {
        writeReplaceStock360Enabled(dataStore, enabled)
    }

    override suspend fun setAutoOpen360OnHazard(enabled: Boolean) {
        dataStore.edit { it[KEY_AUTO_360_ON_HAZARD] = enabled }
    }

    override suspend fun setAutoOpen360OnReverse(enabled: Boolean) {
        dataStore.edit { it[KEY_AUTO_360_ON_REVERSE] = enabled }
    }

    override suspend fun setReturnHomeAfterBootEnabled(enabled: Boolean) {
        writeReturnHomeAfterBootEnabled(dataStore, enabled)
    }

    override suspend fun setQuickSlotPackage(slot: QuickLaunchSlot, packageName: String?) {
        writeQuickSlotPackage(dataStore, slot, packageName)
    }

    override suspend fun setQuickSlotFullscreen(slot: QuickLaunchSlot, fullscreen: Boolean) {
        writeQuickSlotFullscreen(dataStore, slot, fullscreen)
    }

    override suspend fun resetQuickApps() {
        resetQuickAppsInDataStore(dataStore)
    }

    override suspend fun setShowMedia(shown: Boolean) {
        dataStore.edit { it[KEY_SHOW_MEDIA] = shown }
    }

    override suspend fun setShowCalendar(shown: Boolean) {
        dataStore.edit { it[KEY_SHOW_CALENDAR] = shown }
    }

    override suspend fun setCarModel(id: String) {
        withContext(ioDispatcher) {
            dataStore.edit { p ->
                val imports = decodeImportedModels(p[KEY_IMPORTED]).filter {
                    importedFile(modelsDirReadOnly(), it).exists()
                }
                p[KEY_MODEL] = resolveModelId(id, imports)
            }
        }
    }

    override suspend fun setNightMode(mode: NightMode) {
        dataStore.edit { it[KEY_NIGHT_MODE] = mode.name }
    }

    override suspend fun setCarColor(id: String) {
        dataStore.edit { it[KEY_CAR_COLOR] = carColor(id).id }
    }

    override suspend fun setPlate(raw: String) {
        dataStore.edit { it[KEY_PLATE] = sanitizePlate(raw) }
    }

    override suspend fun setShowBubble(shown: Boolean) {
        dataStore.edit { it[KEY_BUBBLE] = shown }
    }

    override suspend fun setBubblePosition(x: Float, y: Float) {
        val (nx, ny) = clampBubble(x, y, BUBBLE_SIZE_DP.toFloat())
        dataStore.edit {
            it[KEY_BUBBLE_X] = nx
            it[KEY_BUBBLE_Y] = ny
        }
    }

    override suspend fun importModel(uri: Uri): Result<ImportedModel> = withContext(ioDispatcher) {
        runCatching { copyImport(uri) }.onSuccess { model ->
            dataStore.edit { p ->
                val current = decodeImportedModels(p[KEY_IMPORTED]).filter {
                    importedFile(modelsDirReadOnly(), it).exists()
                }
                p[KEY_IMPORTED] = encodeImportedModels(current + model)
                p[KEY_MODEL] = model.id
            }
        }
    }

    override suspend fun deleteImportedModel(model: ImportedModel) = withContext(ioDispatcher) {
        importedFile(modelsDirReadOnly(), model).delete()
        dataStore.edit { p ->
            val updated = decodeImportedModels(p[KEY_IMPORTED]).filterNot { it.id == model.id }
            p[KEY_IMPORTED] = encodeImportedModels(updated)
            if (p[KEY_MODEL] == model.id) {
                p[KEY_MODEL] = CAR_MODELS.first().id
            }
        }
        Unit
    }

    override fun modelFile(model: ImportedModel): File =
        importedFile(modelsDirReadOnly(), model)

    override suspend fun decodeModelBitmap(file: File): Bitmap? = withContext(ioDispatcher) {
        if (!file.exists()) return@withContext null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = inSampleSizeFor(bounds.outWidth, bounds.outHeight)
        }
        BitmapFactory.decodeFile(file.path, opts)
    }

    private fun modelsDirReadOnly(): File = File(appContext.filesDir, "models")

    private fun ensureModelsDir(): File = modelsDirReadOnly().apply { mkdirs() }

    private fun copyImport(uri: Uri): ImportedModel {
        val name = queryName(uri) ?: "model"
        val id = UUID.randomUUID().toString()
        val target = File(ensureModelsDir(), importedFileName(id))
        var total = 0L
        try {
            val input = appContext.contentResolver.openInputStream(uri) ?: error("Không mở được ảnh")
            input.use { ins ->
                target.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        total += n
                        if (!modelSizeOk(total)) error("Ảnh quá lớn (tối đa 8 MB)")
                        out.write(buf, 0, n)
                    }
                }
            }
            if (!modelSizeOk(total)) error("Ảnh quá lớn (tối đa 8 MB)")
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(target.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) error("Tệp không phải ảnh")
            return ImportedModel(id, name)
        } catch (t: Throwable) {
            target.delete()
            throw t
        }
    }

    private fun queryName(uri: Uri): String? {
        val proj = arrayOf(OpenableColumns.DISPLAY_NAME)
        appContext.contentResolver.query(uri, proj, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0) c.getString(i)?.takeIf { it.isNotBlank() }?.let { return it }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    }

    private fun parseAdasViewMode(raw: String?): AdasViewMode = when (raw) {
        AdasViewMode.SIMULATION.name -> AdasViewMode.SIMULATION
        else -> AdasViewMode.AR
    }

    private companion object {
        val KEY_SHOW_MEDIA = booleanPreferencesKey("show_media")
        val KEY_SHOW_CALENDAR = booleanPreferencesKey("show_calendar")
        val KEY_MODEL = stringPreferencesKey("model_id")
        val KEY_IMPORTED = stringPreferencesKey("imported_models")
        val KEY_CAR_COLOR = stringPreferencesKey("car_color")
        val KEY_PLATE = stringPreferencesKey("plate")
        val KEY_BUBBLE = booleanPreferencesKey("show_bubble")
        val KEY_BUBBLE_X = floatPreferencesKey("bubble_x")
        val KEY_BUBBLE_Y = floatPreferencesKey("bubble_y")
        val KEY_ADAS_VIEW_MODE = stringPreferencesKey("adas_view_mode")
        val KEY_ADAS_AUDIO_ALERT = booleanPreferencesKey("adas_audio_alert")
    }
}

private val KEY_PANE_APP = stringPreferencesKey("pane_app")
private val KEY_TARGET_PANE = stringPreferencesKey("target_pane")
private val KEY_ACTIVE_PANE_SLOT = stringPreferencesKey("active_pane_slot")
private val KEY_LEFT_PANE_APP = stringPreferencesKey("left_pane_app")
private val KEY_RIGHT_PANE_APP = stringPreferencesKey("right_pane_app")
private val KEY_LAST_RESTORE_ATTEMPT_MS = longPreferencesKey("last_restore_attempt_ms")
private val KEY_LAST_RESTORE_SUCCESS_MS = longPreferencesKey("last_restore_success_ms")
private val KEY_TURN_SIGNAL_CAM_ENABLED = booleanPreferencesKey("turn_signal_cam_enabled")
private val KEY_TURN_CAMERA_DVR_LAYOUT = booleanPreferencesKey("turn_camera_dvr_layout")
private val KEY_REPLACE_STOCK_360_ENABLED = booleanPreferencesKey("replace_stock_360_enabled")
private val KEY_AUTO_360_ON_HAZARD = booleanPreferencesKey("auto_360_on_hazard")
private val KEY_AUTO_360_ON_REVERSE = booleanPreferencesKey("auto_360_on_reverse")
private val KEY_RETURN_HOME_AFTER_BOOT_ENABLED = booleanPreferencesKey("return_home_after_boot_enabled")
private val KEY_QUICK_NAV_PKG = stringPreferencesKey("quick_slot_nav_pkg")
private val KEY_QUICK_MEDIA1_PKG = stringPreferencesKey("quick_slot_media1_pkg")
private val KEY_QUICK_BROWSER_PKG = stringPreferencesKey("quick_slot_browser_pkg")
private val KEY_QUICK_AUDIO_PKG = stringPreferencesKey("quick_slot_audio_pkg")
private val KEY_QUICK_VOICE_PKG = stringPreferencesKey("quick_slot_voice_pkg")
private val KEY_QUICK_RADIO_PKG = stringPreferencesKey("quick_slot_radio_pkg")
private val KEY_QUICK_FULLSCREEN_SLOTS = stringPreferencesKey("quick_slot_fullscreen_slots")

internal data class PersistedCam360AndQuickPrefs(
    val turnSignalCamEnabled: Boolean = true,
    val replaceStock360Enabled: Boolean = true,
    val returnHomeAfterBootEnabled: Boolean = true,
    val quickApps: QuickAppsConfig = QuickAppsConfig(),
)

private fun quickSlotKey(slot: QuickLaunchSlot) = when (slot) {
    QuickLaunchSlot.NAV -> KEY_QUICK_NAV_PKG
    QuickLaunchSlot.MEDIA1 -> KEY_QUICK_MEDIA1_PKG
    QuickLaunchSlot.BROWSER -> KEY_QUICK_BROWSER_PKG
    QuickLaunchSlot.AUDIO -> KEY_QUICK_AUDIO_PKG
    QuickLaunchSlot.VOICE -> KEY_QUICK_VOICE_PKG
    QuickLaunchSlot.RADIO -> KEY_QUICK_RADIO_PKG
}

internal fun readQuickAppsFromPreferences(p: Preferences): QuickAppsConfig = QuickAppsConfig(
    navPkg = p[KEY_QUICK_NAV_PKG]?.trim()?.takeIf { it.isNotEmpty() },
    media1Pkg = p[KEY_QUICK_MEDIA1_PKG]?.trim()?.takeIf { it.isNotEmpty() },
    browserPkg = p[KEY_QUICK_BROWSER_PKG]?.trim()?.takeIf { it.isNotEmpty() },
    audioPkg = p[KEY_QUICK_AUDIO_PKG]?.trim()?.takeIf { it.isNotEmpty() },
    voicePkg = p[KEY_QUICK_VOICE_PKG]?.trim()?.takeIf { it.isNotEmpty() },
    radioPkg = p[KEY_QUICK_RADIO_PKG]?.trim()?.takeIf { it.isNotEmpty() },
    fullscreenSlots = parseFullscreenQuickSlots(p[KEY_QUICK_FULLSCREEN_SLOTS]),
)

internal suspend fun readPersistedCam360AndQuickPrefs(
    dataStore: DataStore<Preferences>,
): PersistedCam360AndQuickPrefs {
    val p = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .first()
    return PersistedCam360AndQuickPrefs(
        turnSignalCamEnabled = p[KEY_TURN_SIGNAL_CAM_ENABLED] ?: true,
        replaceStock360Enabled = p[KEY_REPLACE_STOCK_360_ENABLED] ?: true,
        returnHomeAfterBootEnabled = p[KEY_RETURN_HOME_AFTER_BOOT_ENABLED] ?: true,
        quickApps = readQuickAppsFromPreferences(p),
    )
}

internal suspend fun writeTurnSignalCamEnabled(
    dataStore: DataStore<Preferences>,
    enabled: Boolean,
) {
    dataStore.edit { it[KEY_TURN_SIGNAL_CAM_ENABLED] = enabled }
}

internal suspend fun writeReplaceStock360Enabled(
    dataStore: DataStore<Preferences>,
    enabled: Boolean,
) {
    dataStore.edit { it[KEY_REPLACE_STOCK_360_ENABLED] = enabled }
}

internal suspend fun writeReturnHomeAfterBootEnabled(
    dataStore: DataStore<Preferences>,
    enabled: Boolean,
) {
    dataStore.edit { it[KEY_RETURN_HOME_AFTER_BOOT_ENABLED] = enabled }
}

internal suspend fun writeQuickSlotPackage(
    dataStore: DataStore<Preferences>,
    slot: QuickLaunchSlot,
    packageName: String?,
) {
    val clean = packageName?.trim()?.takeIf { it.isNotEmpty() }
    val key = quickSlotKey(slot)
    dataStore.edit { p ->
        if (clean == null) p.remove(key) else p[key] = clean
    }
}

internal suspend fun writeQuickSlotFullscreen(
    dataStore: DataStore<Preferences>,
    slot: QuickLaunchSlot,
    fullscreen: Boolean,
) {
    dataStore.edit { p ->
        val current = parseFullscreenQuickSlots(p[KEY_QUICK_FULLSCREEN_SLOTS])
        val updated = if (fullscreen) current + slot else current - slot
        p[KEY_QUICK_FULLSCREEN_SLOTS] = encodeFullscreenQuickSlots(updated)
    }
}

internal suspend fun resetQuickAppsInDataStore(dataStore: DataStore<Preferences>) {
    dataStore.edit { p ->
        p.remove(KEY_QUICK_NAV_PKG)
        p.remove(KEY_QUICK_MEDIA1_PKG)
        p.remove(KEY_QUICK_BROWSER_PKG)
        p.remove(KEY_QUICK_AUDIO_PKG)
        p.remove(KEY_QUICK_VOICE_PKG)
        p.remove(KEY_QUICK_RADIO_PKG)
        p.remove(KEY_QUICK_FULLSCREEN_SLOTS)
    }
}

private fun parseSlot(raw: String?): PaneSlot? = when (raw) {
    PaneSlot.LEFT.name -> PaneSlot.LEFT
    PaneSlot.RIGHT.name -> PaneSlot.RIGHT
    else -> null
}

internal suspend fun readPersistedPaneState(dataStore: DataStore<Preferences>): PersistedPaneState {
    val p = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .first()
    return PersistedPaneState(
        targetPane = parsePaneLaunchMode(p[KEY_TARGET_PANE]),
        activeSlot = parseSlot(p[KEY_ACTIVE_PANE_SLOT]),
        activeApp = p[KEY_PANE_APP],
        leftApp = p[KEY_LEFT_PANE_APP],
        rightApp = p[KEY_RIGHT_PANE_APP],
        lastRestoreAttemptMs = p[KEY_LAST_RESTORE_ATTEMPT_MS] ?: 0L,
        lastRestoreSuccessMs = p[KEY_LAST_RESTORE_SUCCESS_MS] ?: 0L,
    )
}

internal suspend fun writeTargetPaneState(
    dataStore: DataStore<Preferences>,
    mode: PaneLaunchMode,
) {
    dataStore.edit { it[KEY_TARGET_PANE] = mode.name }
}

internal fun isFlattenedComponentBlockedFromPane(
    flattenedComponent: String?,
    extraFullscreenPackages: Set<String> = emptySet(),
): Boolean {
    val pkg = flattenedComponent?.substringBefore('/')?.trim().orEmpty()
    if (pkg.isEmpty()) return false
    return isAutoRestoreBlockedPackage(pkg, extraFullscreenPackages)
}

/**
 * Reads persisted floating-pane state and actively scrubs any stale legacy entries (e.g.
 * `ivicar.cn.ivicaravm`, `com.hcn.autoeq`, `com.hcn.autosetting`, `com.termux`,
 * `com.android.settings`, or fullscreen quick-slot apps left over from an older APK install)
 * directly from [dataStore] so they can NEVER be `auto-restore`d into a floating slot.
 */
internal suspend fun sanitizePersistedPaneState(
    dataStore: DataStore<Preferences>,
    extraFullscreenPackages: Set<String> = emptySet(),
): PersistedPaneState {
    val raw = readPersistedPaneState(dataStore)
    val activeBlocked = isFlattenedComponentBlockedFromPane(raw.activeApp, extraFullscreenPackages)
    val leftBlocked = isFlattenedComponentBlockedFromPane(raw.leftApp, extraFullscreenPackages)
    val rightBlocked = isFlattenedComponentBlockedFromPane(raw.rightApp, extraFullscreenPackages)
    if (activeBlocked || leftBlocked || rightBlocked) {
        dataStore.edit { p ->
            if (activeBlocked) {
                p.remove(KEY_ACTIVE_PANE_SLOT)
                p.remove(KEY_PANE_APP)
            }
            if (leftBlocked) {
                p.remove(KEY_LEFT_PANE_APP)
            }
            if (rightBlocked) {
                p.remove(KEY_RIGHT_PANE_APP)
            }
        }
    }
    return raw.copy(
        activeSlot = if (activeBlocked) null else raw.activeSlot,
        activeApp = if (activeBlocked) null else raw.activeApp,
        leftApp = if (leftBlocked) null else raw.leftApp,
        rightApp = if (rightBlocked) null else raw.rightApp,
    )
}

internal suspend fun writeActivePaneState(
    dataStore: DataStore<Preferences>,
    slot: PaneSlot?,
    flattenedComponent: String?,
    syncedTargetPane: PaneLaunchMode? = null,
    extraFullscreenPackages: Set<String> = emptySet(),
) {
    val blocked = isFlattenedComponentBlockedFromPane(flattenedComponent, extraFullscreenPackages)
    dataStore.edit { p ->
        if (slot == null || flattenedComponent == null || blocked) {
            p.remove(KEY_ACTIVE_PANE_SLOT)
            p.remove(KEY_PANE_APP)
        } else {
            p[KEY_ACTIVE_PANE_SLOT] = slot.name
            p[KEY_PANE_APP] = flattenedComponent
            if (slot == PaneSlot.LEFT) {
                p[KEY_LEFT_PANE_APP] = flattenedComponent
                if (p[KEY_RIGHT_PANE_APP] == flattenedComponent) {
                    p.remove(KEY_RIGHT_PANE_APP)
                }
            } else {
                p[KEY_RIGHT_PANE_APP] = flattenedComponent
                if (p[KEY_LEFT_PANE_APP] == flattenedComponent) {
                    p.remove(KEY_LEFT_PANE_APP)
                }
            }
            if (syncedTargetPane != null) {
                p[KEY_TARGET_PANE] = syncedTargetPane.name
            }
        }
    }
}