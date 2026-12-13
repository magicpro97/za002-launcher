package com.magicpro97.za002launcher

import android.app.Application
import dagger.hilt.android.HiltAndroidApp

/**
 * Application entry point annotated with [@HiltAndroidApp] for compile-time Dagger/Hilt DI.
 * Zero runtime reflection or service-locator graph overhead for 8–10h/day head-unit operation.
 */
@HiltAndroidApp
class Za002App : Application() {

    override fun onCreate() {
        super.onCreate()
        Http.install(this)
    }
}
