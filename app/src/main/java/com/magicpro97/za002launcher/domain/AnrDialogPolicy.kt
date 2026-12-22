package com.magicpro97.za002launcher.domain

internal object AnrDialogPolicy {
    val protectedPackages = setOf(
        "android", "com.android.systemui", "com.magicpro97.za002launcher",
        "ivicar.cn.ivicaravm", "com.magicpro97.camprobe",
    )
    private val protectedNames = listOf(
        "za002", "system", "hệ thống", "ivicar", "camprobe", "cam probe", "avm",
    )
    private val titlePattern = Regex(
        """(.+?) (?:isn't responding|isn’t responding|is not responding|không phản hồi)[.!]?""",
        RegexOption.IGNORE_CASE,
    )
    private val androidProcess = Regex("""^(?:(?:process|quá trình) )?android(?::.*)?$""", RegexOption.IGNORE_CASE)
    private val formatChars = Regex("""\p{Cf}""")
    private val spaces = Regex("""[\s\p{Zs}]+""")

    private fun normalize(text: String) = text.replace(formatChars, "").replace(spaces, " ").trim()

    fun skipReason(
        hasClose: Boolean,
        hasWait: Boolean,
        title: String?,
        nowMs: Long,
        lastClickMs: Long?,
        protectedLabels: Set<String> = emptySet(),
    ): String? {
        if (!hasClose || !hasWait) return "missing_button"
        val label = titlePattern.matchEntire(normalize(title.orEmpty()))?.groupValues?.get(1)
            ?: return "unknown_title"
        if (label.none { it.isLetterOrDigit() } ||
            label.lowercase() in setOf("app", "application", "ứng dụng", "process", "quá trình", "unknown", "null")
        ) return "unknown_title"
        if (androidProcess.matches(label) ||
            protectedNames.any { label.contains(it, ignoreCase = true) } ||
            protectedPackages.any { it != "android" && label.contains(it, ignoreCase = true) } ||
            protectedLabels.any { normalize(it).equals(label, ignoreCase = true) }
        ) return "protected"
        if (lastClickMs != null && nowMs - lastClickMs < 2_000L) return "cooldown"
        return null
    }
}
