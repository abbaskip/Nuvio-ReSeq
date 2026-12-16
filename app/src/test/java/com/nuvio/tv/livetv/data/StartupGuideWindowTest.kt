package com.nuvio.tv.livetv.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupGuideWindowTest {
    @Test fun `playlist-only changes reuse the guide but new matching inputs invalidate it`() {
        val channel = com.nuvio.tv.livetv.model.LiveChannel("p|1", "p", "Test", "Sports", "sports", null,
            null, "sport", "Sports", 1, "https://example.invalid/1")
        val old = listOf(channel)
        assertTrue(sameGuideChannels(old, listOf(channel.copy(url = "https://example.invalid/2", logo = "logo"))))
        for (changed in listOf(channel.copy(tvgId = "new"), channel.copy(tvgName = "new"), channel.copy(name = "new"),
                channel.copy(groupId = "new"), channel.copy(key = "p|2"))) {
            assertFalse(sameGuideChannels(old, listOf(changed)))
        }
        assertFalse(sameGuideChannels(old, emptyList()))
    }

    @Test fun `updated source files keep committed listings available during import`() {
        val old = "4|true|24|4|primary:100:1,secondary:200:3,|17|50:1234"
        val updated = old.replace("primary:100:1", "primary:110:2")
        assertTrue(canDisplayCommittedGuide(old, updated))
        assertFalse(canDisplayCommittedGuide(old, updated.replace("primary", "replacement")))
        assertFalse(canDisplayCommittedGuide(old, updated.replace("secondary:200:3,", "")))
        assertFalse(canDisplayCommittedGuide(old, updated.replace("|17|", "|18|")))
        assertTrue(canDisplayCommittedGuide(old, updated.replace("50:1234", "51:1240")))
    }
}
