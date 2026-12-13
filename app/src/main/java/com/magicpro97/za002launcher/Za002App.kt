package com.magicpro97.za002launcher

import android.app.Application
import com.magicpro97.za002launcher.di.AppContainer
import com.magicpro97.za002launcher.di.DefaultAppContainer

/**
 * Application entry point owning the process-scoped [AppContainer] (Google Manual DI guide).
 * Keeps long-lived repositories, pooled HTTP client, and logging bound to the Application context
 * instead of an Activity lifecycle.
 */
class Za002App : Application() {

    internal lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        Http.install(this)
        container = DefaultAppContainer(this)
    }
}
