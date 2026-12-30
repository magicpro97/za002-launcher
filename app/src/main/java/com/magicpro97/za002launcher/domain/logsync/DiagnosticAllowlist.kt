package com.magicpro97.za002launcher.domain.logsync

import java.time.Instant

internal const val LOG_SYNC_MAX_LINE_BYTES = 2_048

private val prefix = Regex("""^(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?Z) tag=carprobe (.+)$""")
private val number = Regex("[0-9]{1,18}")
private val version = Regex("[0-9]{1,5}(?:\\.[0-9]{1,5}){1,3}")
private val exceptionName = Regex("[A-Za-z][A-Za-z0-9_]{0,63}")
private val trimReason = Regex("trim-[0-9]{1,2}")
private val sourceSha = Regex("[a-f0-9]{40}")

private data class Field(
    val name: String,
    val encode: (String) -> String?,
    val keep: Boolean = true,
)

private fun categorical(name: String, vararg allowed: String) =
    Field(name, { value -> value.takeIf { it in allowed }?.let { "\"$it\"" } })

private fun bool(name: String) = Field(name, { it.takeIf { v -> v == "true" || v == "false" } })
private fun numeric(name: String, max: Long, keep: Boolean = true) = Field(name, { value ->
    value.takeIf(number::matches)?.toLongOrNull()?.takeIf { it in 0..max }?.toString()
}, keep)

private fun flag(name: String) = categorical(name, "YES", "NO", "UNKNOWN", "DENIED")
private fun state(name: String) = categorical(name, "ON", "OFF", "UNKNOWN", "DENIED")
private fun eligibility(name: String) = categorical(name, "CANDIDATE", "UNAVAILABLE", "UNKNOWN")
private fun tier(name: String) = categorical(name, "NORMAL", "REDUCED", "SUSPENDED")

private val resourceFields = listOf(numeric("pssKb", 67_108_864), numeric("availMb", 65_536), bool("low"), tier("tier"))
private val lagFields = listOf(numeric("lagMs", 86_400_000))
private val thermalFields = listOf(tier("tier"), categorical("source", "hal", "sysfs"),
    numeric("hal", 6), tier("fallback"), numeric("atMs", Long.MAX_VALUE, keep = false))
private val evictFields = listOf(Field("reason", { value ->
    if (value == "low-memory" || trimReason.matches(value)) "\"$value\"" else null
}), bool("visible"))

private val capabilityFields = listOf(
    categorical("mode", "readOnly"), Field("writeVerified", { it.takeIf { v -> v == "false" } }),
    bool("wifiCandidate"), eligibility("wifiEligibility"), flag("wifiHardware"),
    flag("wifiReadPermission"), flag("wifiChangePermission"), flag("wifiSystemApp"),
    flag("wifiOwnerRole"), flag("wifiExistingRole"), flag("wifiRestrictionClear"), state("wifiState"),
    bool("mobileCandidate"), eligibility("mobileEligibility"), flag("mobileHardware"),
    flag("mobileActiveSubscription"), flag("mobileDefaultStable"), flag("mobileModifyPermission"),
    flag("mobileExistingAuthorization"), flag("mobileCarrierPrivilege"), state("mobileState"),
    Field("airplaneCandidate", { it.takeIf { v -> v == "false" } }),
    categorical("airplaneEligibility", "UNAVAILABLE"), categorical("airplaneWriter", "UNKNOWN"), state("airplaneState"),
)

private val versionFields = listOf(numeric("versionCode", Int.MAX_VALUE.toLong()),
    Field("versionName", { it.takeIf(version::matches)?.let { v -> "\"$v\"" } }))

private fun availabilityReason(name: String) = categorical(name, "HARDWARE", "PERMISSION", "ACCESS",
    "RESTRICTION", "SUBSCRIPTION", "STATE", "CANDIDATE", "NOT_CHECKED")
private fun observer(name: String) = categorical(name, "NOT_ATTEMPTED", "REGISTRATION_ATTEMPTED", "REGISTERED", "UNAVAILABLE", "STALE_BINDING")
private val observerFields = listOf(availabilityReason("wifiReason"), flag("wifiFlag"), observer("wifiObserver"),
    availabilityReason("mobileReason"), flag("mobileFlag"), observer("mobileObserver"))
private val headerFields = listOf(categorical("layout", "INACTIVE", "NO_CAPABILITY", "PARK_REQUIRED",
    "GEOMETRY", "RESERVED_LOCKED", "VISIBLE"), state("wifi"), state("mobile"), bool("parked"), bool("pending"))

private val commandFields = listOf(categorical("control", "WIFI", "MOBILE"),
    categorical("outcome", "CONFIRMED", "ALREADY_TARGET_NO_WRITE", "REQUEST_REJECTED_OR_UNAVAILABLE",
        "UNKNOWN", "DENIED", "TIMEOUT", "CANCELLED_PARK_LOST", "CANCELLED_FOREGROUND",
        "BINDING_CHANGED", "OBSERVATION_FAILED"),
    bool("requestAcceptanceObserved"))

private val enginePreviewFields = listOf(categorical("outcome",
    "COMPLETED_OR_REVOKED", "WARNING", "SINK_FAILED", "OBSERVATION_FAILED", "CANCELLED"))
private val engineCapabilityFields = listOf(
    categorical("automotive", "YES", "NO", "UNKNOWN"),
    categorical("permissionDefined", "YES", "NO", "UNKNOWN"),
    categorical("permissionGranted", "YES", "NO", "UNKNOWN"),
    categorical("playback", "ACTIVE", "IDLE_OBSERVED", "UNKNOWN"),
    categorical("pedal", "NOT_AAOS", "PERMISSION_ABSENT", "PERMISSION_NOT_GRANTED", "PROPERTY_NOT_VERIFIED", "OBSERVATION_UNKNOWN"),
    categorical("audio", "BUSY", "ROUTE_PRIORITY_UNVERIFIED", "OBSERVATION_UNKNOWN"),
)

private fun consistentEngineCapability(values: Map<String, String>): Boolean = try {
    fun raw(name: String) = requireNotNull(values[name]).removeSurrounding("\"")
    val audit = DiagnosticMarker.EngineCapability(DiagnosticMarker.EngineFlag.valueOf(raw("automotive")),
        DiagnosticMarker.EngineFlag.valueOf(raw("permissionDefined")), DiagnosticMarker.EngineFlag.valueOf(raw("permissionGranted")),
        DiagnosticMarker.EnginePlayback.valueOf(raw("playback")))
    audit.pedal.name == raw("pedal") && audit.audio.name == raw("audio")
} catch (_: IllegalArgumentException) { false }

private val updaterCapabilityFields = listOf(
    Field("sdk", { value -> value.takeIf(number::matches)?.toIntOrNull()?.takeIf { it in 1..1000 }?.toString() }),
    categorical("picker", "AVAILABLE", "UNAVAILABLE"),
    categorical("installerPermission", "AVAILABLE", "UNAVAILABLE"),
    categorical("installerComponent", "AVAILABLE", "UNAVAILABLE"),
    categorical("network", "AVAILABLE", "UNAVAILABLE"),
    categorical("source", "NOT_CHECKED", "LISTING_AVAILABLE", "CONTENT_READ_CONFIRMED", "CONTENT_UNVERIFIED", "INCOMPLETE", "UNAVAILABLE"),
)

/**
 * Exact marker schemas only. Unknown/malformed lines are omitted, never partially copied.
 * Output is ASCII JSONL using only fixed field names and validated enum/numeric/boolean values.
 * The local ISO timestamp is reduced to UTC epoch minute; exact time and uptime are omitted.
 */
internal fun sanitizeDiagnosticLine(line: String): String? {
    if (line.length > LOG_SYNC_MAX_LINE_BYTES || line.any { it.code !in 32..126 }) return null
    val parts = prefix.matchEntire(line) ?: return null
    val minute = try { Instant.parse(parts.groupValues[1]).epochSecond / 60 }
        catch (_: RuntimeException) { return null }
    if (minute < 0) return null
    val body = parts.groupValues[2]

    fun encode(kind: String, tail: String, schema: List<Field>): String? {
        val tokens = tail.split(' ')
        if (tokens.size != schema.size) return null
        val values = LinkedHashMap<String, String>()
        for ((index, field) in schema.withIndex()) {
            val token = tokens[index]
            val label = "${field.name}="
            if (!token.startsWith(label)) return null
            val encoded = field.encode(token.substring(label.length)) ?: return null
            if (field.keep) values[field.name] = encoded
        }
        if (kind == "engineCapability" && !consistentEngineCapability(values)) return null
        if (kind == "networkCapability") {
            for (control in listOf("wifi", "mobile")) {
                if ((values["${control}Candidate"] == "true") != (values["${control}Eligibility"] == "\"CANDIDATE\"")) return null
            }
        }
        if (kind == "networkCommand") {
            if (values["outcome"] == "\"CONFIRMED\"" && values["requestAcceptanceObserved"] != "true") return null
            if (values["outcome"] == "\"ALREADY_TARGET_NO_WRITE\"" && values["requestAcceptanceObserved"] != "false") return null
        }
        return buildString {
            append("{\"epochMinute\":$minute,\"kind\":\"$kind\"")
            for ((key, value) in values) append(",\"$key\":$value")
            append('}')
        }.takeIf { it.length <= LOG_SYNC_MAX_LINE_BYTES }
    }
    fun fixed(kind: String) = "{\"epochMinute\":$minute,\"kind\":\"$kind\"}"

    return when {
        body.startsWith("enginePreviewTerminal ") -> encode("enginePreviewTerminal", body.removePrefix("enginePreviewTerminal "), enginePreviewFields)
        body.startsWith("engineCapability ") -> encode("engineCapability", body.removePrefix("engineCapability "), engineCapabilityFields)
        body.startsWith("resource pssKb=") -> encode("resourceSample", body.removePrefix("resource "), resourceFields)
        body.startsWith("resource responsive ") -> encode("resourceResponsive", body.removePrefix("resource responsive "), lagFields)
        body.startsWith("resource main stalled ") -> encode("resourceMainStalled", body.removePrefix("resource main stalled "), lagFields)
        body.startsWith("resource sample failed=") ->
            if (exceptionName.matches(body.removePrefix("resource sample failed="))) fixed("resourceSampleFailed") else null
        body.startsWith("thermal tier=") -> encode("thermalTier", body.removePrefix("thermal "), thermalFields)
        body == "thermal fallback unavailable" -> fixed("thermalFallbackUnavailable")
        body.startsWith("mem evict ") -> encode("memoryEviction", body.removePrefix("mem evict "), evictFields)
        body.startsWith("networkCapability ") -> {
            val tail = body.removePrefix("networkCapability ")
            val count = tail.count { it == ' ' } + 1
            val schema = when (count) {
                capabilityFields.size -> capabilityFields
                capabilityFields.size + versionFields.size -> capabilityFields + versionFields
                else -> return null
            }
            encode("networkCapability", tail, schema)
        }
        body.startsWith("networkObserver ") -> encode("networkObserver", body.removePrefix("networkObserver "), observerFields)
        body.startsWith("networkHeader ") -> encode("networkHeader", body.removePrefix("networkHeader "), headerFields)
        body.startsWith("networkCommand ") -> encode("networkCommand", body.removePrefix("networkCommand "), commandFields)
        body.startsWith("updaterCapability ") -> encode("updaterCapability", body.removePrefix("updaterCapability "), updaterCapabilityFields)
        else -> null
    }
}

/** Validate restored outbox bytes again before any provider operation; no arbitrary stored JSON. */
internal fun isSanitizedDiagnosticRecord(record: String, requireProvenance: Boolean = false): Boolean {
    if (record.length > LOG_SYNC_MAX_LINE_BYTES || !record.startsWith('{') || !record.endsWith('}')) return false
    val allParts = record.substring(1, record.length - 1).split(',')
    val provenance = listOf(numeric("producerVersionCode", Int.MAX_VALUE.toLong()),
        Field("producerVersionName", { it.takeIf(version::matches)?.let { v -> "\"$v\"" } }),
        Field("producerRevision", { it.takeIf(sourceSha::matches)?.let { v -> "\"$v\"" } }))
    val hasProvenance = allParts.size >= 5 && allParts[allParts.size - 3].startsWith("\"producerVersionCode\":")
    if (requireProvenance && !hasProvenance) return false
    val parts = if (hasProvenance) allParts.dropLast(3) else allParts
    fun validated(field: Field, part: String): String? {
        val prefix = "\"${field.name}\":"
        if (!part.startsWith(prefix)) return null
        val encoded = part.removePrefix(prefix)
        val raw = if (encoded.startsWith('"') && encoded.endsWith('"')) encoded.substring(1, encoded.length - 1) else encoded
        return encoded.takeIf { field.encode(raw) == encoded }
    }
    if (hasProvenance) for ((index, field) in provenance.withIndex()) {
        val value = validated(field, allParts[allParts.size - 3 + index]) ?: return false
        if (field.name == "producerVersionCode" && value == "0") return false
    }
    if (parts.size < 2 || !parts[0].startsWith("\"epochMinute\":") || !parts[1].startsWith("\"kind\":\"")) return false
    val minute = parts[0].substringAfter(':')
    if (!number.matches(minute) || minute.toLongOrNull() == null || minute.toLong().toString() != minute) return false
    val kind = parts[1].substringAfter("\"kind\":\"").removeSuffix("\"")
    val schema = when (kind) {
        "resourceSample" -> resourceFields
        "resourceResponsive", "resourceMainStalled" -> lagFields
        "resourceSampleFailed", "thermalFallbackUnavailable" -> emptyList()
        "thermalTier" -> thermalFields.filter { it.keep }
        "memoryEviction" -> evictFields
        "networkCapability" -> if (parts.size == capabilityFields.size + versionFields.size + 2)
            capabilityFields + versionFields else capabilityFields
        "networkObserver" -> observerFields
        "networkHeader" -> headerFields
        "networkCommand" -> commandFields
        "updaterCapability" -> updaterCapabilityFields
        "engineCapability" -> engineCapabilityFields
        "enginePreviewTerminal" -> enginePreviewFields
        else -> return false
    }
    if (parts[1] != "\"kind\":\"$kind\"" || parts.size != schema.size + 2) return false
    val values = LinkedHashMap<String, String>()
    for ((index, field) in schema.withIndex()) {
        val prefix = "\"${field.name}\":"
        val part = parts[index + 2]
        if (!part.startsWith(prefix)) return false
        val encoded = part.removePrefix(prefix)
        val raw = if (encoded.startsWith('"') && encoded.endsWith('"')) encoded.substring(1, encoded.length - 1) else encoded
        if (field.encode(raw) != encoded) return false
        values[field.name] = encoded
    }
    if (kind == "engineCapability" && !consistentEngineCapability(values)) return false
    if (kind == "networkCapability") for (control in listOf("wifi", "mobile")) {
        if ((values["${control}Candidate"] == "true") != (values["${control}Eligibility"] == "\"CANDIDATE\"")) return false
    }
    if (kind == "networkCommand") {
        if (values["outcome"] == "\"CONFIRMED\"" && values["requestAcceptanceObserved"] != "true") return false
        if (values["outcome"] == "\"ALREADY_TARGET_NO_WRITE\"" && values["requestAcceptanceObserved"] != "false") return false
    }
    return true
}
