package com.magicpro97.za002launcher.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Collects the startup/interaction trace that ships as res/raw/baseline.prof. */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() {
        rule.collect(packageName = "com.magicpro97.za002launcher") {
            pressHome()
            startActivityAndWait()
            // Let the clock/weather/calendar first frame and the pane probes run.
            Thread.sleep(3_000)
        }
    }
}
