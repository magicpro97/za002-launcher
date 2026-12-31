package com.magicpro97.za002launcher.di

import android.content.Context
import com.magicpro97.za002launcher.data.AddressProvider
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.data.Http
import com.magicpro97.za002launcher.CanAccessibilityBridge
import com.magicpro97.za002launcher.CarProbe
import com.magicpro97.za002launcher.CarSignals
import com.magicpro97.za002launcher.Vf3UsbCan
import com.magicpro97.za002launcher.MediaWatcher
import com.magicpro97.za002launcher.activitycenter.ActivityCenterNotificationRepository
import com.magicpro97.za002launcher.activitycenter.DefaultActivityCenterNotificationRepository
import com.magicpro97.za002launcher.activitycenter.DefaultScreenToolsRepository
import com.magicpro97.za002launcher.activitycenter.DefaultTpmsRepository
import com.magicpro97.za002launcher.activitycenter.DefaultVehicleHealthRepository
import com.magicpro97.za002launcher.activitycenter.ScreenToolsRepository
import com.magicpro97.za002launcher.activitycenter.TpmsDebugOverride
import com.magicpro97.za002launcher.activitycenter.TpmsRepository
import com.magicpro97.za002launcher.activitycenter.VehicleHealthRepository
import com.magicpro97.za002launcher.data.AppGridRepository
import com.magicpro97.za002launcher.data.CarPrefsRepository
import com.magicpro97.za002launcher.data.DefaultAppGridRepository
import com.magicpro97.za002launcher.data.DefaultCarPrefsRepository
import com.magicpro97.za002launcher.data.DefaultWeatherRepository
import com.magicpro97.za002launcher.data.TrimCallbacks
import com.magicpro97.za002launcher.data.WeatherRepository
import com.magicpro97.za002launcher.data.driving.DrivingLock
import com.magicpro97.za002launcher.data.gear.GearSource
import com.magicpro97.za002launcher.data.gpsSpeed
import com.magicpro97.za002launcher.data.usb.UsbFrameRouter
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class IoDispatcher

/**
 * Factory for ViewModel-scoped runtime controllers (CAN signals, probe, media session, address)
 * whose lifecycles start/stop with [com.magicpro97.za002launcher.ui.HomeViewModel].
 */
interface VehicleRuntimeFactory {
    fun createCarSignals(): CarSignals
    fun createCarProbe(signals: CarSignals): CarProbe
    fun createMediaWatcher(): MediaWatcher
    fun createAddressProvider(onToast: (String) -> Unit): AddressProvider
    fun gpsSpeedFlow(): Flow<Int>
}

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideProcessScope(@IoDispatcher io: CoroutineDispatcher): CoroutineScope =
        CoroutineScope(SupervisorJob() + io)


    @Provides
    @Singleton
    @IoDispatcher
    fun provideIoDispatcher(): CoroutineDispatcher = Dispatchers.IO

    @Provides
    @Singleton
    fun provideCarPrefsRepository(
        @ApplicationContext context: Context,
        @IoDispatcher ioDispatcher: CoroutineDispatcher,
    ): CarPrefsRepository = DefaultCarPrefsRepository(context, ioDispatcher)

    @Provides
    @Singleton
    fun provideWeatherRepository(
        @ApplicationContext context: Context,
        http: Http,
        @IoDispatcher ioDispatcher: CoroutineDispatcher,
    ): WeatherRepository = DefaultWeatherRepository(context, http, ioDispatcher)

    @Provides
    @Singleton
    fun provideAppGridRepository(
        @ApplicationContext context: Context,
        @IoDispatcher ioDispatcher: CoroutineDispatcher,
    ): AppGridRepository = DefaultAppGridRepository(context, ioDispatcher)

    @Provides
    @Singleton
    internal fun provideActivityCenterNotificationRepository(
        @ApplicationContext context: Context,
        trimCallbacks: TrimCallbacks,
        @IoDispatcher ioDispatcher: CoroutineDispatcher,
    ): ActivityCenterNotificationRepository =
        DefaultActivityCenterNotificationRepository(context, trimCallbacks, ioDispatcher)

    @Provides
    @Singleton
    fun provideScreenToolsRepository(): ScreenToolsRepository =
        DefaultScreenToolsRepository()

    @Provides
    @Singleton
    fun provideVehicleHealthRepository(
        @ApplicationContext context: Context,
        @IoDispatcher ioDispatcher: CoroutineDispatcher,
    ): VehicleHealthRepository =
        DefaultVehicleHealthRepository(context, ioDispatcher)

    @Provides
    @Singleton
    internal fun provideTpmsRepository(
        @ApplicationContext context: Context,
        appLog: AppLog,
        gearSource: GearSource,
        debugOverride: TpmsDebugOverride,
        @IoDispatcher ioDispatcher: CoroutineDispatcher,
    ): TpmsRepository =
        DefaultTpmsRepository(context, appLog, gearSource, debugOverride, ioDispatcher)

    @Provides
    @Singleton
    internal fun provideVf3UsbCan(
        @ApplicationContext context: Context,
        appLog: AppLog,
        router: UsbFrameRouter,
    ): Vf3UsbCan = Vf3UsbCan(context, router, appLog::writeProbe)

    @Provides
    @Singleton
    internal fun provideVehicleRuntimeFactory(
        @ApplicationContext context: Context,
        appLog: AppLog,
        http: Http,
        a11yBridge: CanAccessibilityBridge,
        gearSource: GearSource,
        drivingLock: DrivingLock,
        trimCallbacks: TrimCallbacks,
        usbCan: Vf3UsbCan,
    ): VehicleRuntimeFactory = object : VehicleRuntimeFactory {
        override fun createCarSignals(): CarSignals =
            CarSignals(context, a11yBridge, gearSource, drivingLock, usbCan, probe = appLog::writeProbe)
        override fun createCarProbe(signals: CarSignals): CarProbe = CarProbe(context, appLog, http, signals)
        override fun createMediaWatcher(): MediaWatcher = MediaWatcher(context)
        override fun createAddressProvider(onToast: (String) -> Unit): AddressProvider =
            AddressProvider(context, appLog, http, drivingLock, trimCallbacks, onToast)
        override fun gpsSpeedFlow(): Flow<Int> = context.gpsSpeed()
    }
}
