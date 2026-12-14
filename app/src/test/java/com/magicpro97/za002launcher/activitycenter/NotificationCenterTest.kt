package com.magicpro97.za002launcher.activitycenter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationCenterTest {

    private val ownPkg = "com.magicpro97.za002launcher"

    private fun sample(
        key: String = "0|com.zing.zalo|1|null|10001",
        pkg: String = "com.zing.zalo",
        app: String = "Zalo",
        title: String = "Tin nhắn mới",
        body: String = "Đã tới điểm đón",
        ts: Long = 1_000_000L,
        clearable: Boolean = true,
        ongoing: Boolean = false,
        groupSummary: Boolean = false,
    ) = IncomingNotification(
        key = key,
        packageName = pkg,
        appName = app,
        title = title,
        body = body,
        postedAtMs = ts,
        isClearable = clearable,
        isOngoing = ongoing,
        isGroupSummary = groupSummary,
    )

    @Test
    fun filtersOwnPackageAndGroupSummaries() {
        val store = NotificationStoreLogic(ownPkg)
        val own = store.onPosted(sample(pkg = ownPkg, key = "own|1"))
        assertFalse(own.accepted)
        assertFalse(own.shouldAutoClearStatusBar)

        val summary = store.onPosted(sample(key = "sum|1", groupSummary = true))
        assertFalse(summary.accepted)
        assertFalse(summary.shouldAutoClearStatusBar)
        assertTrue(store.snapshot().isEmpty())
    }

    @Test
    fun autoClearGuardPreventsOnRemovedFromDeletingImportedNotification() {
        val store = NotificationStoreLogic(ownPkg)
        assertTrue("autoClear must default to true", store.isAutoClearEnabled())

        val post = store.onPosted(sample(key = "k1", ts = 5_000L), nowMs = 5_000L)
        assertTrue(post.accepted)
        assertTrue(post.shouldAutoClearStatusBar)
        assertEquals(1, post.items.size)

        // Immediately after cancelNotification(key), OS fires onNotificationRemoved(key).
        val removal = store.onSystemRemoved("k1", nowMs = 5_120L)
        assertTrue(removal.ignoredBecauseAutoCleared)
        assertFalse(removal.removed)
        assertEquals(1, store.snapshot().size)
        assertEquals("k1", store.snapshot().first().key)
    }

    @Test
    fun neverAutoClearsOngoingOrNonClearableNotifications() {
        val store = NotificationStoreLogic(ownPkg)

        val nav = store.onPosted(sample(key = "nav|1", pkg = "com.google.android.apps.maps", ongoing = true, clearable = false))
        assertTrue(nav.accepted)
        assertFalse("must never cancel ongoing navigation", nav.shouldAutoClearStatusBar)

        val call = store.onPosted(sample(key = "call|1", pkg = "com.android.dialer", ongoing = true, clearable = true))
        assertTrue(call.accepted)
        assertFalse("must never cancel ongoing call", call.shouldAutoClearStatusBar)

        val pinned = store.onPosted(sample(key = "pin|1", clearable = false, ongoing = false))
        assertTrue(pinned.accepted)
        assertFalse("must never cancel non-clearable notification", pinned.shouldAutoClearStatusBar)

        // When navigation ends externally, onSystemRemoved removes it because it was never auto-cleared.
        val ended = store.onSystemRemoved("nav|1", nowMs = 10_000L)
        assertFalse(ended.ignoredBecauseAutoCleared)
        assertTrue(ended.removed)
        assertEquals(2, store.snapshot().size)
    }

    @Test
    fun respectsDisabledAutoClearToggle() {
        val store = NotificationStoreLogic(ownPkg)
        store.setAutoClearEnabled(false)
        val post = store.onPosted(sample(key = "k2"))
        assertTrue(post.accepted)
        assertFalse(post.shouldAutoClearStatusBar)
    }

    @Test
    fun boundsInMemoryListTo50NewestFirstAndSupportsDismissClearRead() {
        val store = NotificationStoreLogic(ownPkg, maxInMemory = MAX_IN_MEMORY_NOTIFICATIONS)
        for (i in 1..60) {
            store.onPosted(sample(key = "k$i", ts = i * 1_000L), nowMs = i * 1_000L)
        }
        val list = store.snapshot()
        assertEquals(50, list.size)
        assertEquals("k60", list.first().key)
        assertEquals("k11", list.last().key)
        assertEquals(50, store.unreadCount())

        store.markAllRead()
        assertEquals(0, store.unreadCount())

        store.dismiss("k60")
        assertEquals(49, store.snapshot().size)
        assertEquals("k59", store.snapshot().first().key)

        store.clearAll()
        assertTrue(store.snapshot().isEmpty())
    }

    @Test
    fun persistedJsonRoundTripCapsAt30Entries() {
        val items = (1..40).map { i ->
            ActivityNotification(
                id = "k$i",
                key = "k$i",
                packageName = "pkg.$i",
                appName = "App $i",
                title = "Tiêu đề $i",
                body = "Nội dung $i",
                postedAtMs = i * 100L,
                isClearable = true,
                isOngoing = false,
                unread = i % 2 == 0,
            )
        }
        val json = items.encodePersistedNotifications()
        val decoded = json.decodePersistedNotifications()
        assertEquals(MAX_PERSISTED_NOTIFICATIONS, decoded.size)
        assertEquals("k1", decoded.first().key)
        assertEquals("Tiêu đề 1", decoded.first().title)
        assertEquals("k30", decoded.last().key)
        assertTrue("corrupt json must fail safely", "{bad".decodePersistedNotifications().isEmpty())
    }

    @Test
    fun formatsRelativeTimeAndUnreadBadge() {
        val now = 10_000_000L
        assertEquals("Vừa xong", (now - 15_000L).formatRelativeTimeVi(now))
        assertEquals("5 phút trước", (now - 5 * 60_000L).formatRelativeTimeVi(now))
        assertEquals("2 giờ trước", (now - 2 * 3_600_000L).formatRelativeTimeVi(now))
        assertEquals("3 ngày trước", (now - 3 * 86_400_000L).formatRelativeTimeVi(now))

        assertNull(0.formatUnreadBadge())
        assertEquals("1", 1.formatUnreadBadge())
        assertEquals("99", 99.formatUnreadBadge())
        assertEquals("99+", 100.formatUnreadBadge())
    }
}
