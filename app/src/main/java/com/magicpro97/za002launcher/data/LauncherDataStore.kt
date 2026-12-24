package com.magicpro97.za002launcher.data

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import com.magicpro97.za002launcher.data.camera.CameraMapMigration
import com.magicpro97.za002launcher.data.camera.CameraOrientationMigration

internal const val PREFS_LOG = "Za002Prefs"

internal val Context.launcherDataStore: DataStore<Preferences> by preferencesDataStore(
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
