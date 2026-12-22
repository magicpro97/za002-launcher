package com.magicpro97.za002launcher.di

import android.content.Context
import com.magicpro97.za002launcher.AppLog
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface AppEntryPoints {
    fun appLog(): AppLog
}

internal fun Context.applicationLog(): AppLog =
    EntryPointAccessors.fromApplication(this, AppEntryPoints::class.java).appLog()
