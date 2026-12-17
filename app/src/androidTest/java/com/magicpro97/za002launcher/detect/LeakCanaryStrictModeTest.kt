package com.magicpro97.za002launcher.detect

import android.os.StrictMode
import android.os.strictmode.Violation
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.magicpro97.za002launcher.BuildConfig
import com.magicpro97.za002launcher.MainActivity
import leakcanary.LeakAssertions
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import java.util.concurrent.ConcurrentLinkedQueue

@RunWith(AndroidJUnit4::class)
class LeakCanaryStrictModeTest {
    @get:Rule
    val strictMode = LeakVmPolicyRule()

    @Test
    fun launcherTeardownPassesLeakCanary() {
        grantLauncherTestPermissions()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        ActivityScenario.launch(MainActivity::class.java).use { it.recreate() }
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        MemoryTestProbe(context).use { it.settle() }
        LeakAssertions.assertNoLeaks()
    }
}

class LeakVmPolicyRule : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            if (!BuildConfig.DEBUG) {
                base.evaluate()
                return
            }
            val violations = ConcurrentLinkedQueue<Violation>()
            val oldPolicy = StrictMode.getVmPolicy()
            val policy = StrictMode.VmPolicy.Builder(oldPolicy)
                .detectActivityLeaks()
                .detectLeakedClosableObjects()
                .detectLeakedRegistrationObjects()
                .detectLeakedSqlLiteObjects()
                .penaltyListener({ command -> command.run() }) { violations.add(it) }
                .build()
            var testFailure: Throwable? = null
            try {
                StrictMode.setVmPolicy(policy)
                base.evaluate()
            } catch (failure: Throwable) {
                testFailure = failure
                throw failure
            } finally {
                StrictMode.setVmPolicy(oldPolicy)
                if (violations.isNotEmpty()) {
                    val failure = AssertionError("${violations.size} StrictMode VM violation(s)")
                    violations.forEach(failure::addSuppressed)
                    if (testFailure == null) throw failure
                    testFailure.addSuppressed(failure)
                }
            }
        }
    }
}
