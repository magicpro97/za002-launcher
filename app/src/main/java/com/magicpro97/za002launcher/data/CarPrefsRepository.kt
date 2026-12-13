package com.magicpro97.za002launcher.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.Immutable
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.magicpro97.za002launcher.CAR_MODELS
import com.magicpro97.za002launcher.CarColor
import com.magicpro97.za002launcher.DEFAULT_PLATE
import com.magicpro97.za002launcher.ImportedModel
import com.magicpro97.za002launcher.carColor
import com.magicpro97.za002launcher.clampBubble
import com.magicpro97.za002launcher.decodeImportedModels
import com.magicpro97.za002launcher.encodeImportedModels
import com.magicpro97.za002launcher.importedFile
import com.magicpro97.za002launcher.importedFileName
import com.magicpro97.za002launcher.inSampleSizeFor
import com.magicpro97.za002launcher.modelSizeOk
import com.magicpro97.za002launcher.resolveModelId
import com.magicpro97.za002launcher.sanitizePlate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

/** Persisted user preferences for widgets, car pane, and remembered column app. */
@Immutable
internal data class CarPreferences(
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
)

internal const val BUBBLE_SIZE_DP = 56
internal const val DEFAULT_BUBBLE_X = 1538f
internal const val DEFAULT_BUBBLE_Y = 10f

internal interface CarPrefsRepository {
    val preferences: Flow<CarPreferences>

    suspend fun getPaneApp(): String?
    suspend fun setPaneApp(flattenedComponent: String?)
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

private val Context.launcherDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "launcher_prefs",
    produceMigrations = { context ->
        // Migrate existing SharedPreferences cleanly on upgrade without losing owner settings.
        listOf(
            SharedPreferencesMigration(context, "car"),
            SharedPreferencesMigration(context, "widgets"),
            SharedPreferencesMigration(context, "windows"),
        )
    },
)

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
            val dir = modelsDir()
            val imports = decodeImportedModels(p[KEY_IMPORTED]).filter { importedFile(dir, it).exists() }
            CarPreferences(
                showMedia = p[KEY_SHOW_MEDIA] ?: true,
                showCalendar = p[KEY_SHOW_CALENDAR] ?: true,
                carModelId = resolveModelId(p[KEY_MODEL], imports),
                importedModels = imports,
                carColorId = carColor(p[KEY_CAR_COLOR].orEmpty()).id,
                plate = p[KEY_PLATE]?.let(::sanitizePlate) ?: DEFAULT_PLATE,
                showBubble = p[KEY_BUBBLE] ?: true,
                bubbleX = p[KEY_BUBBLE_X] ?: DEFAULT_BUBBLE_X,
                bubbleY = p[KEY_BUBBLE_Y] ?: DEFAULT_BUBBLE_Y,
                paneApp = p[KEY_PANE_APP],
            )
        }

    override suspend fun getPaneApp(): String? = preferences.first().paneApp

    override suspend fun setPaneApp(flattenedComponent: String?) {
        dataStore.edit { p ->
            if (flattenedComponent == null) p.remove(KEY_PANE_APP) else p[KEY_PANE_APP] = flattenedComponent
        }
    }

    override suspend fun setShowMedia(shown: Boolean) {
        dataStore.edit { it[KEY_SHOW_MEDIA] = shown }
    }

    override suspend fun setShowCalendar(shown: Boolean) {
        dataStore.edit { it[KEY_SHOW_CALENDAR] = shown }
    }

    override suspend fun setCarModel(id: String) {
        dataStore.edit { p ->
            val imports = decodeImportedModels(p[KEY_IMPORTED]).filter { importedFile(modelsDir(), it).exists() }
            p[KEY_MODEL] = resolveModelId(id, imports)
        }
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
                val current = decodeImportedModels(p[KEY_IMPORTED]).filter { importedFile(modelsDir(), it).exists() }
                p[KEY_IMPORTED] = encodeImportedModels(current + model)
                p[KEY_MODEL] = model.id
            }
        }
    }

    override suspend fun deleteImportedModel(model: ImportedModel) = withContext(ioDispatcher) {
        importedFile(modelsDir(), model).delete()
        dataStore.edit { p ->
            val updated = decodeImportedModels(p[KEY_IMPORTED]).filterNot { it.id == model.id }
            p[KEY_IMPORTED] = encodeImportedModels(updated)
            if (p[KEY_MODEL] == model.id) {
                p[KEY_MODEL] = CAR_MODELS.first().id
            }
        }
        Unit
    }

    override fun modelFile(model: ImportedModel): File = importedFile(modelsDir(), model)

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

    private fun modelsDir(): File = File(appContext.filesDir, "models").apply { mkdirs() }

    private fun copyImport(uri: Uri): ImportedModel {
        val name = queryName(uri) ?: "model"
        val id = UUID.randomUUID().toString()
        val target = File(modelsDir(), importedFileName(id))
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
        val KEY_PANE_APP = stringPreferencesKey("pane_app")
    }
}
