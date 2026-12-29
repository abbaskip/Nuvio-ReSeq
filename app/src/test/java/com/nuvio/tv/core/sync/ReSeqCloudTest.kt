package com.nuvio.tv.core.sync

import com.nuvio.tv.domain.model.UserProfile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class ReSeqCloudTest {
    private val users = listOf(UserProfile(1, "Main", "#000000"))
    private val names = mapOf("reseq_profile:1" to "Main")
    private val device = names + mapOf(
        "key:1:tvdb" to "tvdb-example",
        "reseq_setup:1:usenet" to """{"providers":[{"host":"example.invalid","password":"dummy"}]}""",
        "playlists" to """[{"id":"a","xtreamServer":"https://example.invalid","xtreamPassword":"dummy"}]"""
    )
    private val hashes = device.mapValues { fingerprint(it.value) }

    @Test fun independentPlatformAndRoundTrip() {
        assertEquals("reseq", RESEQ_PLATFORM)
        val fresh = reconcileCloud(device, emptyMap(), emptyMap(), CloudChoice.MERGE)
        val remote = cloudFields(Json.parseToJsonElement(cloudDocument(fresh).toString()).jsonObject)
        val restored = reconcileCloud(names, remote, emptyMap(), CloudChoice.MERGE)
        assertEquals(device, restored)
        val parsed = validatedSetup(users, names, restored)
        assertEquals(device["playlists"], parsed.getJSONObject("playlists").getString("v"))
        assertFalse(parsed.has("key:1:tvdb"))
    }

    @Test fun independentChangesMergeAndExplicitRemovalPropagates() {
        val here = device + ("key:1:tvdb" to "changed")
        val there = device - "playlists"
        val result = reconcileCloud(here, there, hashes, CloudChoice.MERGE)
        assertEquals(here - "playlists", result)
        assertEquals("[]", validatedSetup(users, here, result).getJSONObject("playlists").getString("v"))
        assertEquals(there, reconcileCloud(there, device, hashes, CloudChoice.MERGE))
    }

    @Test fun divergentChangesRequireAnExplicitChoice() {
        val here = device + ("key:1:tvdb" to "first")
        val there = device + ("key:1:tvdb" to "second")
        for (baseline in listOf(hashes, emptyMap())) {
            assertThrows(CloudConflict::class.java) { reconcileCloud(here, there, baseline, CloudChoice.MERGE) }
        }
        assertEquals(here, reconcileCloud(here, there, hashes, CloudChoice.DEVICE))
        assertEquals(there, reconcileCloud(here, there, hashes, CloudChoice.CLOUD))
        assertThrows(CloudConflict::class.java) { reconcileCloud(here, emptyMap(), hashes, CloudChoice.MERGE) }
    }

    @Test fun neverAcceptOtherPlatformsOrUnknownSettings() {
        for (json in listOf("""{"version":2,"features":{}}""", """{"version":1,"features":{"layout_settings":{}}}""",
            """{"version":1,"features":{"reseq_settings":{"key:1:tvdb":42}}}""")) {
            assertThrows(IllegalArgumentException::class.java) { cloudFields(Json.parseToJsonElement(json).jsonObject) }
        }
        for ((field, value) in listOf("private_home" to "secret", "key:2:tvdb" to "other", "playlists" to """[{"id":""}]""")) {
            assertThrows(IllegalArgumentException::class.java) { validatedSetup(users, names, device + (field to value)) }
        }
        assertThrows(IllegalArgumentException::class.java) { cloudDocument(mapOf("oversized" to "x".repeat(524288))) }
    }

    @Test fun profileMismatchCannotAssignCredentials() {
        val other = device + ("reseq_profile:1" to "Other")
        assertThrows(CloudProfilesChanged::class.java) { reconcileCloud(names, other, emptyMap(), CloudChoice.MERGE) }
        assertThrows(CloudProfilesChanged::class.java) { validatedSetup(users, names, other) }
        assertThrows(CloudProfilesChanged::class.java) {
            reconcileCloud(names, device - "reseq_profile:1", emptyMap(), CloudChoice.MERGE)
        }
    }

    @Test fun unreadableKeyDoesNotEraseSavedKey() {
        val missing = device - "key:1:tvdb"
        assertEquals(device, reconcileCloud(missing, device, hashes, CloudChoice.MERGE))
        assertEquals(missing, reconcileCloud(missing, device, hashes, CloudChoice.MERGE, setOf("key:1:tvdb")))
        val rotated = device + ("key:1:tvdb" to "rotated")
        assertThrows(CloudConflict::class.java) {
            reconcileCloud(missing, rotated, hashes, CloudChoice.MERGE, setOf("key:1:tvdb"))
        }
    }

    @Test fun absentMixedOrderIsNotAnEditAndInvalidUrlsCannotBecomeSlots() {
        val ranked = device + ("source_order:1" to """["builtin:watchhub","iptv-playlist:a"]""")
        val baseline = ranked.mapValues { fingerprint(it.value) }
        assertEquals(ranked, reconcileCloud(device, ranked, baseline, CloudChoice.MERGE))
        assertEquals(ranked, reconcileCloud(ranked, device, baseline, CloudChoice.MERGE))
        for (urls in listOf("""["reseq://apps"]""", """["https://example.test/manifest.json"]""",
            """["iptv-playlist:id","iptv-playlist:id"]""")) {
            assertThrows(IllegalArgumentException::class.java) {
                validatedSetup(users, device, device + ("source_order:1" to urls))
            }
        }
    }
}
