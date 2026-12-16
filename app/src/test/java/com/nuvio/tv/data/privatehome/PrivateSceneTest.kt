package com.nuvio.tv.data.privatehome

import com.nuvio.tv.data.remote.dto.*
import org.junit.Assert.*
import org.junit.Test

class PrivateSceneTest {
    @Test fun usesStructuredSceneIdentityWithoutDatabaseIds() {
        val scene = PrivateScene(MetaPreviewDto(name = "Another Sunrise"),
            MetaDto("hidden", "movie", "Another Sunrise", studio = mapOf("name" to "Blue Sky"),
                date = "2024-02-29", performers = listOf(mapOf("name" to "Zoë Fox"))), null)
        assertEquals(listOf("BlueSky 24.02.29", "Another Sunrise", "Blue Sky Zoe Fox"), scene.queries)
        assertEquals(0, scene.rank("BlueSky.24.02.29.Zoe.Fox.1080p"))
        assertEquals(0, scene.rank("Blue.Sky.20240229.Another_Sunrise.WEB-DL"))
        assertNull(scene.rank("BlueSky.240228.Another.Sunrise.2160p"))
        assertNull(scene.rank("Other.Studio.24.02.29.1080p"))
        assertNull(scene.rank("BlueSky.Zoe.Fox.Unrelated"))
    }

    @Test fun labelsAndFileAlternativesKeepSceneNumbersAndRemoveEncodingTags() {
        val scene = PrivateScene(MetaPreviewDto(name = "Blue Sky - Zoe Fox - Long Road Part 2 (2024-05-06)"),
            null, null, "BlueSky.24.05.06.Zoe.Fox.1080p.WEB-DL.x264-GROUP.mkv")
        assertEquals("BlueSky 24.05.06", scene.queries.first())
        assertTrue("BlueSky Zoe Fox" in scene.queries)
        assertTrue("Long Road Part 2" in scene.queries)
        assertNull(scene.rank("BlueSky.24.05.06.Long.Road.Part.1"))
        assertNotNull(scene.rank("BlueSky.240506.Long.Road.Part.2"))
        val bracket = PrivateScene(MetaPreviewDto(name = "[Blue Sky] Long Road", released = "2024-05-06T00:00:00Z"), null, null)
        assertEquals("BlueSky 24.05.06", bracket.queries.first())
        assertNotNull(bracket.rank("Long.Road.1080p"))
    }

    @Test fun invalidDateAndOpaqueSecretsAreNeverQueries() {
        val hidden = PrivateScene(MetaPreviewDto(id = "opaque", name = "https://host/key", description = "Secret",
            studio = "token=never", released = "2023-02-29"), null, null, "d7b837fc24b83daa1833aacdeb73602f.mkv")
        assertTrue(hidden.queries.isEmpty())
        val invalid = PrivateScene(MetaPreviewDto(name = "New Day", studio = "Studio", date = "2024-13-42"), null, null)
        assertEquals(listOf("New Day"), invalid.queries)
    }

    @Test fun respectsWordBoundariesAndNumberedScenes() {
        val movie = PrivateScene(MetaPreviewDto(name = "Night"), null, null)
        assertNull(movie.rank("Midnight.1080p"))
        val scene = PrivateScene(MetaPreviewDto(name = "Long Road"), null, VideoDto("private", title = "Scene 2"))
        assertEquals("Long Road Scene 2", scene.queries.first())
        assertNull(scene.rank("Long.Road.Scene.3.1080p"))
        assertNotNull(scene.rank("Long_Road_Scene_2_1080p"))
    }

    @Test fun keepsEpisodeIdentity() {
        val scene = PrivateScene(MetaPreviewDto(name = "Test Show"), null, VideoDto("secret", season = 2, episode = 5))
        assertEquals(listOf("Test Show S02E05"), scene.queries)
        assertNotNull(scene.rank("Test.Show.S02E05.720p"))
        assertNull(scene.rank("Test.Show.S02E06.720p"))
        assertNull(scene.rank("Other.Show.S02E05.720p"))
    }
}
