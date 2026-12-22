package com.magicpro97.za002launcher.di

import android.content.Context
import com.magicpro97.za002launcher.AirScan
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.Http
import com.magicpro97.za002launcher.BootHomeGuard
import com.magicpro97.za002launcher.ResourceManager
import com.magicpro97.za002launcher.DiagnosticSsh
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface AppEntryPoints {
    fun bootHomeGuard(): BootHomeGuard
    fun resourceManager(): ResourceManager
    fun diagnosticSsh(): DiagnosticSsh
    fun airScan(): AirScan
    fun appLog(): AppLog
    fun http(): Http
}

internal fun Context.appEntryPoints(): AppEntryPoints =
    EntryPointAccessors.fromApplication(this, AppEntryPoints::class.java)

internal fun Context.applicationLog(): AppLog = appEntryPoints().appLog()
