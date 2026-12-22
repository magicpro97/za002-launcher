package com.magicpro97.za002launcher.startup

import com.magicpro97.za002launcher.di.appEntryPoints
import com.magicpro97.za002launcher.di.applicationLog
import android.content.Context
import android.os.UserManager
import androidx.startup.Initializer
import com.magicpro97.za002launcher.data.AppLog
import com.magicpro97.za002launcher.work.scheduleDailyHousekeeping
import java.util.concurrent.Executors

/**
 * First ordered Jetpack App Startup initializer: binds the process-wide [AppLog] and installs the
 * synchronous crash handler before any Activity/Service/Worker executes. Zero disk I/O on Main Thread.
 */
class CrashLoggerInitializer : Initializer<AppLog> {

    override fun create(context: Context): AppLog {
        val appContext = context.applicationContext
        val appLog = appContext.applicationLog()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                appLog.writeCrashSync(thread.name, throwable)
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, throwable)
        }
        return appLog
    }

    override fun dependencies(): List<Class<out Initializer<*>>> = emptyList()
}

/**
 * Second ordered initializer: registers the HTTP cache directory path lazily (does NOT instantiate
 * OkHttp or open sockets during cold start).
 */
class HttpClientInitializer : Initializer<Unit> {

    override fun create(context: Context) {
        val appContext = context.applicationContext
        appContext.appEntryPoints().http().install(appContext)
    }

    override fun dependencies(): List<Class<out Initializer<*>>> =
        listOf(CrashLoggerInitializer::class.java)
}

/**
 * Third ordered initializer: schedules the daily [com.magicpro97.za002launcher.work.HousekeepingWorker]
 * on a background daemon thread so WorkManager's on-demand SQLite initialization never blocks the
 * cold-start Main Thread after an ACC head-unit reboot.
 */
class HousekeepingInitializer : Initializer<Unit> {

    override fun create(context: Context) {
        val appContext = context.applicationContext
        val unlocked = runCatching {
            appContext.getSystemService(UserManager::class.java)?.isUserUnlocked ?: true
        }.getOrDefault(true)
        if (!unlocked) return
        val exec = Executors.newSingleThreadExecutor { r ->
            Thread(r, "startup-work").apply { isDaemon = true }
        }
        exec.execute {
            try {
                appContext.scheduleDailyHousekeeping()
            } finally {
                exec.shutdown()
            }
        }
    }

    override fun dependencies(): List<Class<out Initializer<*>>> =
        listOf(CrashLoggerInitializer::class.java, HttpClientInitializer::class.java)
}
