package com.magicpro97.za002launcher.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AnrDialogPolicyTest {
    private fun reason(title: String?, last: Long? = null) =
        AnrDialogPolicy.skipReason(true, true, title, 3_000, last, setOf("Camera 360"))

    @Test fun allowsOrdinaryEnglishAndVietnameseAnrs() {
        assertNull(reason("Maps isn't responding"))
        assertNull(reason("Bản đồ không phản hồi"))
        assertNull(reason("Music isn’t responding."))
    }

    @Test fun requiresBothButtons() {
        for ((close, wait) in listOf(false to true, true to false, false to false)) {
            assertEquals("missing_button", AnrDialogPolicy.skipReason(close, wait, "Maps isn't responding", 0, null))
        }
    }

    @Test fun protectsNamesPackagesAndLocalizedLabels() {
        listOf(
            "ZA002 Launcher", "com.magicpro97.za002launcher", "System UI", "Android System",
            "System", "Process android", "com.android.systemui", "Giao diện hệ thống",
            "IVICAR", "ivicar.cn.ivicaravm", "Camera 360", "CamProbe", "com.magicpro97.camprobe",
            "S\u200Eystem UI", "android", "Quá trình android:service", "AVM",
        ).forEach { assertEquals(it, "protected", reason("$it không phản hồi")) }
    }

    @Test fun rejectsMissingAndAmbiguousTitles() {
        listOf(null, "", "App isn't responding", "không phản hồi", "Maps keeps stopping", "… không phản hồi")
            .forEach { assertEquals(it, "unknown_title", reason(it)) }
    }

    @Test fun throttlesRepeatedClicks() {
        assertEquals("cooldown", reason("Maps isn't responding", 1_001))
        assertNull(reason("Maps isn't responding", 1_000))
    }
}
