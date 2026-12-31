package com.magicpro97.za002launcher.domain.pane

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnBarsPolicyTest {
    private val ready = OwnBarsObservation(
        resumed = true, focused = true, launcherVisible = true, cameraPriority = false,
        reverseGeneration = 1L, paneActive = false, imeVisible = false,
        statusVisible = true, navigationVisible = true, statusControl = true, navigationControl = true,
    )

    @Test fun repeatedRevealNeverMovesFirstDeadlineAndOneAttemptUntilHidden() {
        val policy = OwnBarsPolicy()
        val first = policy.observe(ready, 0L, 1200L)!!
        assertEquals(1200L, first.deadline)
        assertSame(first, policy.observe(ready, 500L, 1200L))
        assertSame(first, policy.observe(ready, 1100L, 1200L))
        assertNull(policy.take(first, ready, 1199L))
        assertEquals(OwnBarsRequest.BOTH, policy.take(first, ready, 1200L))
        assertNull(policy.observe(ready, 1201L, 1200L))
        assertNull(policy.observe(ready.copy(statusVisible = null), 1300L, 300L))
        assertNull(policy.observe(ready.copy(statusVisible = false, navigationVisible = false), 1400L, 1200L))
        assertEquals(2700L, policy.observe(ready, 1500L, 1200L)!!.deadline)
    }

    @Test fun urgentHintOnlyAdvancesDeadlineAndOldTicketCannotDispatch() {
        val policy = OwnBarsPolicy()
        val first = policy.observe(ready, 100L, 1200L)!!
        val earlier = policy.observe(ready, 300L, 300L)!!
        assertEquals(600L, earlier.deadline)
        assertSame(earlier, policy.observe(ready, 350L, 300L))
        assertNull(policy.take(first, ready, 1500L))
        assertEquals(OwnBarsRequest.BOTH, policy.take(earlier, ready, 600L))
        assertNull(policy.take(earlier, ready, 601L))
    }

    @Test fun revokedLifecycleFocusImePriorityAndPaneEpochPreventOldWrite() {
        val revokedStates = listOf(
            ready.copy(resumed = false), ready.copy(focused = false), ready.copy(launcherVisible = false),
            ready.copy(imeVisible = true), ready.copy(imeVisible = null), ready.copy(cameraPriority = true),
            ready.copy(reverseGeneration = 2L), ready.copy(paneActive = true),
        )
        for (revoked in revokedStates) {
            val policy = OwnBarsPolicy()
            val ticket = policy.observe(ready, 0L, 1200L)!!
            assertNull(policy.take(ticket, revoked, 1200L))
            assertNull(policy.take(ticket, ready, 1201L))
        }
        val p = OwnBarsPolicy()
        val stale = p.observe(ready, 0L, 1200L)!!
        p.cancel()
        val new = p.observe(ready, 0L, 1200L)!!
        assertNull(p.take(stale, ready, 1200L))
        assertEquals(OwnBarsRequest.BOTH, p.take(new, ready, 1200L))
    }

    @Test fun invisibleOrUncontrollableBarsCannotBeHidden() {
        val readyHidden = ready.copy(statusVisible = false, navigationVisible = false)
        val p = OwnBarsPolicy()
        assertNull(p.observe(readyHidden, 0L, 300L))
        for (blocked in listOf(ready.copy(imeVisible = null), ready.copy(focused = false),
            ready.copy(statusControl = false, navigationControl = false),
            ready.copy(statusVisible = null, navigationVisible = null))) {
            assertNull(p.observe(blocked, 0L, 300L))
        }
        val ticket = p.observe(ready, 0L, 300L)!!
        assertNull(p.take(ticket, readyHidden, 300L))
        val second = p.observe(ready, 301L, 300L)!!
        assertEquals(OwnBarsRequest.STATUS, p.take(second, ready.copy(navigationControl = false), 601L))
    }

    @Test fun paneNeverRequestsNavigationEvenIfStatusIsUnknownOrHidden() {
        val pane = ready.copy(paneActive = true)
        val p = OwnBarsPolicy()
        assertNull(p.observe(pane.copy(statusVisible = false), 0L, 300L))
        assertNull(p.observe(pane.copy(statusVisible = null), 1L, 300L))
        assertNull(p.observe(pane.copy(statusControl = false), 2L, 300L))
        val ticket = p.observe(pane, 3L, 300L)!!
        assertEquals(OwnBarsRequest.STATUS, p.take(ticket, pane, 303L))
        assertNull(p.observe(pane, 304L, 300L))
        val p2 = OwnBarsPolicy()
        val navOnly = ready.copy(statusVisible = false)
        val navTicket = p2.observe(navOnly, 0L, 300L)!!
        assertEquals(OwnBarsRequest.NAVIGATION, p2.take(navTicket, navOnly, 300L))
    }

    @Test fun oldRevealCannotChangeToAnotherScopeAtDispatchWithoutFreshObservation() {
        val p = OwnBarsPolicy()
        val t = p.observe(ready.copy(navigationVisible = false), 0L, 300L)!!
        assertNull(p.take(t, ready.copy(statusVisible = false), 300L))
        val freshNav = p.observe(ready.copy(statusVisible = false), 301L, 300L)!!
        assertEquals(OwnBarsRequest.NAVIGATION, p.take(freshNav, ready.copy(statusVisible = false), 601L))
    }

    @Test fun eachBarCanRecoverOnItsOwnFreshRevealEvenWhenOtherBarCannotBeControlled() {
        val statusOnly = ready.copy(navigationControl = false)
        val p = OwnBarsPolicy()
        assertEquals(OwnBarsRequest.STATUS, p.take(p.observe(statusOnly, 0L, 300L)!!, statusOnly, 300L))
        assertNull(p.observe(statusOnly, 301L, 300L))
        assertNull(p.observe(statusOnly.copy(statusVisible = false), 302L, 300L))
        assertEquals(OwnBarsRequest.STATUS, p.take(p.observe(statusOnly, 303L, 300L)!!, statusOnly, 603L))

        val navOnly = ready.copy(statusControl = false)
        val q = OwnBarsPolicy()
        assertEquals(OwnBarsRequest.NAVIGATION, q.take(q.observe(navOnly, 0L, 300L)!!, navOnly, 300L))
        assertNull(q.observe(navOnly, 301L, 300L))
        assertNull(q.observe(navOnly.copy(navigationVisible = false), 302L, 300L))
        assertEquals(OwnBarsRequest.NAVIGATION, q.take(q.observe(navOnly, 303L, 300L)!!, navOnly, 603L))
    }

    @Test fun independentRevealsAndControlLossNeverConsumeAnUnwrittenType() {
        val p = OwnBarsPolicy()
        val t = p.observe(ready, 0L, 300L)!!
        assertEquals(OwnBarsRequest.STATUS, p.take(t, ready.copy(navigationControl = false), 300L))
        val onlyNewNav = p.observe(ready, 301L, 300L)!!
        assertEquals(OwnBarsRequest.NAVIGATION, p.take(onlyNewNav, ready, 601L))
        assertNull(p.observe(ready, 602L, 300L))
        assertNull(p.observe(ready.copy(statusVisible = false, navigationVisible = null), 603L, 300L))
        val freshStatus = p.observe(ready, 604L, 300L)!!
        assertEquals(OwnBarsRequest.STATUS, p.take(freshStatus, ready, 904L))

        val q = OwnBarsPolicy()
        val old = q.observe(ready, 0L, 300L)!!
        assertNull(q.take(old, ready.copy(statusControl = false, navigationControl = false), 300L))
        // Reacquired, freshly observed control can schedule; no hide was attempted previously.
        val fresh = q.observe(ready, 301L, 300L)!!
        assertEquals(OwnBarsRequest.BOTH, q.take(fresh, ready, 601L))
    }

    @Test fun simultaneousIndependentRevealsStillShareOneEarliestDeadline() {
        val p = OwnBarsPolicy()
        val old = p.observe(ready.copy(navigationVisible = false), 0L, 1200L)!!
        val both = p.observe(ready, 900L, 1200L)!!
        assertEquals(old.deadline, both.deadline)
        assertNull(p.take(old, ready, 1200L))
        assertEquals(OwnBarsRequest.BOTH, p.take(both, ready, 1200L))
    }

    @Test fun untrackedBoundedNotificationKeepsNavigationUnknownWithoutPositiveEvidence() {
        val fence = PaneBarScopeFence()
        assertTrue(!fence.unknownPane)
        fence.recordBoundedDispatch(BoundedDispatch.CANCELED)
        assertTrue(!fence.unknownPane)
        fence.recordBoundedDispatch(BoundedDispatch.SENT)
        assertTrue(fence.unknownPane)
        fence.recordBoundedDispatch(BoundedDispatch.CANCELED)
        assertTrue(fence.unknownPane)
        val another = PaneBarScopeFence()
        another.recordBoundedDispatch(BoundedDispatch.UNCERTAIN)
        assertTrue(another.unknownPane)
        another.recordBoundedDispatch(BoundedDispatch.SENT)
        assertTrue(another.unknownPane)
    }

    @Test fun runtimeCallersCannotRestoreGlobalWriterOrRawRehideRunnable() {
        val root = File(System.getProperty("user.dir"), "src/main/java/com/magicpro97/za002launcher")
        val files = listOf("MainActivity.kt", "pane/PaneController.kt",
            "activitycenter/ScreenToolsLauncher.kt", "camera/CameraCoordinator.kt", "pane/OwnWindowBars.kt")
        assertTrue(files.all { File(root, it).isFile })
        val all = files.joinToString("\n") { File(root, it).readText() }
        assertTrue(!all.contains("rehideSystemBarsRunnable"))
        assertTrue(!all.contains("policy_control", ignoreCase = true))
        assertTrue(!all.contains("resolveStatusBarPolicyControl"))
        // Legacy AppPane helpers are intentionally untouched, but must have no runtime caller.
        val occurrences = root.walkTopDown().filter { it.extension == "kt" }.sumOf { file ->
            Regex("""\bresolveStatusBarPolicyControl\b""").findAll(file.readText()).count()
        }
        assertEquals(1, occurrences)
        assertTrue(!File(root, "MainActivity.kt").readText().contains("WindowInsetsControllerCompat"))
        // Local route success/moveTaskToBack cannot positively prove all foreign pane absence.
        assertTrue(!File(root, "pane/PaneController.kt").readText().contains("barScope.clear"))
    }
}
