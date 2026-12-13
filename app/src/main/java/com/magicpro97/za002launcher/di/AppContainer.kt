package com.magicpro97.za002launcher.di

import android.content.Context
import com.magicpro97.za002launcher.AddressProvider
import com.magicpro97.za002launcher.AppLog
import com.magicpro97.za002launcher.CarProbe
import com.magicpro97.za002launcher.CarSignals
import com.magicpro97.za002launcher.MediaWatcher
import com.magicpro97.za002launcher.data.AppGridRepository
import com.magicpro97.za002launcher.data.CarPrefsRepository
import com.magicpro97.za002launcher.data.DefaultAppGridRepository
import com.magicpro97.za002launcher.data.DefaultCarPrefsRepository
import com.magicpro97.za002launcher.data.DefaultWeatherRepository
import com.magicpro97.za002launcher.data.WeatherRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * Dependency container following Android's Guide to App Architecture (Manual DI).
 * All collaborators are bound to the Application context or injected as interfaces for testability.
 */
internal interface AppContainer {
    val appContext: Context
    val ioDispatcher: CoroutineDispatcher
    val appLog: AppLog
    val carPrefsRepository: CarPrefsRepository
    val weatherRepository: WeatherRepository
    val appGridRepository: AppGridRepository

    fun createCarSignals(): CarSignals
    fun createCarProbe(signals: CarSignals): CarProbe
    fun createMediaWatcher(): MediaWatcher
    fun createAddressProvider(onToast: (String) -> Unit): AddressProvider
}

internal class DefaultAppContainer(
    context: Context,
    override val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AppContainer {

    override val appContext: Context = context.applicationContext

    override val appLog: AppLog by lazy { AppLog.shared(appContext) }

    override val carPrefsRepository: CarPrefsRepository by lazy {
        DefaultCarPrefsRepository(appContext, ioDispatcher)
    }

    override val weatherRepository: WeatherRepository by lazy {
        DefaultWeatherRepository(appContext, ioDispatcher)
    }

    override val appGridRepository: AppGridRepository by lazy {
        DefaultAppGridRepository(appContext, ioDispatcher)
    }

    override fun createCarSignals(): CarSignals = CarSignals(appContext, appLog::writeProbe)

    override fun createCarProbe(signals: CarSignals): CarProbe = CarProbe(appContext, appLog, signals)

    override fun createMediaWatcher(): MediaWatcher = MediaWatcher(appContext)

    override fun createAddressProvider(onToast: (String) -> Unit): AddressProvider =
        AddressProvider(appContext, onToast)
}
