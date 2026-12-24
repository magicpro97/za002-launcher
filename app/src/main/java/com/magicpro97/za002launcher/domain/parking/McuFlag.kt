package com.magicpro97.za002launcher.domain.parking

/** Null lets the receiver continue looking through the remaining broadcast extras. */
internal fun mcuFlag(value: Any?): Boolean? = when (value) {
    is Boolean -> value
    is Int -> value != 0
    is String -> when (value.trim().lowercase()) {
        "1", "true", "on" -> true
        "0", "false", "off" -> false
        else -> null
    }
    else -> null
}
