package com.nuvio.tv.mobile

import android.app.Application
import android.net.Uri
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class TvOfflineMediaTest {
    @Test fun profileRemovalClearsOnlyItsOwnDownloads() {
        val media = MobileOfflineMedia(RuntimeEnvironment.getApplication())
        val first = MobileVideo(2, "movie", "tt1", "tt1", "Saved")
        val second = first.copy(profile = 3)
        for (video in listOf(first, second)) {
            val partial = File(media.folder(video).apply { mkdirs() }, "media.part").apply { writeText("video") }
            media.publish(video, partial, "mp4")
        }
        media.removeProfile(2)
        assertNull(media.find(first))
        assertNotNull(media.find(second))
    }

    @Test fun downloadedEpisodeOpensFromDiskAfterRestartAndCanBeRemoved() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val media = MobileOfflineMedia(context)
        val episode = MobileVideo(3, "series", "tt1", "tt1:2:4", "Show", 2, 4, "Travel")
        val partial = File(media.folder(episode).apply { mkdirs() }, "media.part")
        partial.writeText("test media")
        assertFalse(media.hasSavedDownloads(3).first())
        assertNull(media.localRoute(episode))
        media.publish(episode, partial, "mkv")
        val reopened = MobileOfflineMedia(context)
        assertTrue(reopened.hasSavedDownloads(3).first())
        assertFalse(reopened.hasSavedDownloads(4).first())
        val entry = reopened.observeSaved(3).first().single()
        assertEquals("Show S2E4 · Travel", entry.video.label)
        val route = requireNotNull(reopened.localRoute(entry.video))
        val playbackUri = Uri.decode(route.removePrefix("player/").substringBefore('/'))
        assertEquals(Uri.fromFile(requireNotNull(reopened.find(episode))).toString(), playbackUri)
        assertEquals("file", Uri.parse(playbackUri).scheme)
        assertTrue(Uri.decode(route).contains("videoId=tt1:2:4&"))
        assertNull(reopened.localRoute(episode.copy(profile = 4)))
        assertNull(reopened.localRoute(episode.copy(videoId = "tt1:2:5", episode = 5)))
        reopened.remove(entry)
        assertFalse(reopened.hasSavedDownloads(3).first())
        assertTrue(reopened.observeSaved(3).first().isEmpty())
        assertNull(reopened.localRoute(episode))
    }
}
