package com.magicpro97.za002launcher.engine

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import com.magicpro97.za002launcher.data.launcherDataStore
import com.magicpro97.za002launcher.domain.engine.EnginePreferenceAction
import com.magicpro97.za002launcher.domain.engine.EnginePreferences
import com.magicpro97.za002launcher.domain.engine.enginePreferenceAfter
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/** Existing DataStore, separate consent keys, no idle job. Caller owns fresh admission. */
@Singleton
internal class EnginePreferenceStore @Inject constructor(@ApplicationContext context: Context) {
    private val store = context.launcherDataStore
    private val lock = Mutex()
    private val drive = booleanPreferencesKey("engine_drive_enabled_v1")
    private val preview = booleanPreferencesKey("engine_preview_consented_v1")
    suspend fun load(): EnginePreferences? = try {
        val p = store.data.first()
        EnginePreferences(p[drive] ?: false, p[preview] ?: false)
    } catch (cancelled: CancellationException) { throw cancelled }
      catch (_: Exception) { null }

    suspend fun mutate(action: EnginePreferenceAction, qualified: () -> Boolean): EnginePreferences? = lock.withLock {
        if (!qualified()) return@withLock null
        try {
            var expected: EnginePreferences? = null
            val saved = store.edit { p ->
                val next = enginePreferenceAfter(EnginePreferences(p[drive] ?: false, p[preview] ?: false),
                    action, qualified()) ?: return@edit
                expected = next
                p[drive] = next.driveEnabled
                p[preview] = next.previewConsented
            }
            val result = EnginePreferences(saved[drive] ?: false, saved[preview] ?: false)
            // A post-write qualification loss never acknowledges a visible success or starts audio.
            val readback = load()
            result.takeIf { expected == result && readback == result && qualified() }
        } catch (cancelled: CancellationException) { throw cancelled }
          catch (_: Exception) { null }
    }
}
