package com.magicpro97.za002launcher.activitycenter

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore

private const val ACTIVITY_CENTER_PREFS_TAG = "Za002ActivityPrefs"

/**
 * Dedicated Preferences DataStore for Activity Center persistence (notification auto-clear toggle,
 * latest 30 lightweight notification snapshots, TPMS wheel bindings, unit, and last-known cache).
 * Kept separate from `launcher_prefs` so notification/TPMS writes never contend with home prefs.
 */
internal val Context.activityCenterDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "activity_center_prefs",
    corruptionHandler = ReplaceFileCorruptionHandler { err ->
        Log.w(ACTIVITY_CENTER_PREFS_TAG, "activity_center_prefs corrupted, resetting cleanly", err)
        emptyPreferences()
    },
)
