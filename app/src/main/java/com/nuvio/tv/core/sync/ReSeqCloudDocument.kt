package com.nuvio.tv.core.sync

import java.security.MessageDigest
import kotlinx.serialization.json.*

internal const val RESEQ_PLATFORM = "reseq"
private const val FEATURE = "reseq_settings"
private const val MAX_BYTES = 512 * 1024
internal typealias CloudFields = Map<String, String>
internal enum class CloudChoice { MERGE, DEVICE, CLOUD }
internal class CloudConflict : Exception()
internal class CloudProfilesChanged : Exception()

internal fun fingerprint(value: String): String =
    MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }

internal fun cloudDocument(fields: CloudFields): JsonObject = buildJsonObject {
    put("version", 1)
    putJsonObject("features") {
        put(FEATURE, JsonObject(fields.mapValues { JsonPrimitive(it.value) }))
    }
}.also { require(it.toString().toByteArray().size <= MAX_BYTES) }

internal fun cloudFields(document: JsonObject?): CloudFields {
    if (document == null) return emptyMap()
    require(document.toString().toByteArray().size <= MAX_BYTES)
    require(document.keys == setOf("version", "features") && document["version"] == JsonPrimitive(1))
    val features = document.getValue("features").jsonObject
    if (features.isEmpty()) return emptyMap()
    require(features.keys == setOf(FEATURE))
    return features.getValue(FEATURE).jsonObject.mapValues { (_, field) ->
        require(field is JsonPrimitive && field.isString)
        field.content
    }
}

// Keep only field fingerprints locally. A newly connected device has no baseline and
// contributes only configured fields. Never guess when two devices edited the same field.
internal fun reconcileCloud(
    local: CloudFields, remote: CloudFields, hashes: CloudFields, choice: CloudChoice,
    removedTvdbKeys: Set<String> = emptySet()
): CloudFields {
    if (choice == CloudChoice.DEVICE) return local
    if (choice == CloudChoice.CLOUD) require(remote.isNotEmpty())
    val names = (local.keys + remote.keys + hashes.keys).filter { it.startsWith("reseq_profile:") }
    for (name in names) {
        if (remote[name] != null && remote[name] != local[name] ||
            choice == CloudChoice.MERGE && hashes[name] != null && local[name]?.let(::fingerprint) != hashes[name]) throw CloudProfilesChanged()
    }
    if (hashes.isNotEmpty() && remote.isEmpty()) throw CloudConflict()
    if (remote.isNotEmpty() && "reseq_profile:1" !in remote) throw CloudProfilesChanged()
    for (field in remote.keys) {
        if (field.startsWith("key:") || field.startsWith("source_order:") ||
            (field.startsWith("reseq_setup:") && field != "reseq_setup:playback")) {
            val id = field.substringAfter(':').substringBefore(':')
            if ("reseq_profile:$id" !in remote) throw CloudProfilesChanged()
        }
    }
    return buildMap {
        for (field in local.keys + remote.keys) {
            val here = local[field]
            val there = remote[field]
            val base = hashes[field]
            val selected = when {
                here == there -> here
                // Missing order means the editor has never saved it, including on older clients.
                field.startsWith("source_order:") && (here == null || there == null) -> here ?: there
                choice == CloudChoice.CLOUD -> there
                // A missing Keystore entry after device restore is not a deletion.
                here == null && field.endsWith(":tvdb") && field !in removedTvdbKeys -> there
                here == null && field.startsWith("key:") && !field.endsWith(":tvdb") && base != null ->
                    throw CloudConflict()
                here?.let(::fingerprint) == base -> there
                there?.let(::fingerprint) == base -> here
                else -> throw CloudConflict()
            }
            if (selected != null) put(field, selected)
        }
    }
}
