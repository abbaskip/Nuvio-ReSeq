package com.nuvio.tv.livetv.ondemand

import com.nuvio.tv.data.cache.LookupDisk
import com.nuvio.tv.livetv.model.PlaylistSource
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VodInfoDiskCacheTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun restartRestoresMetadataWithoutSavingPlaybackCredentials() {
        val source = PlaylistSource("pl", "Test", "", xtreamUsername = "private-name", xtreamPassword = "private-pass")
        val episode = VodEpisode(1, 2, "12", "mp4", "Second", null, null,
            "https://example.org/private-name/private-pass/12.mp4", airDate = LocalDate.parse("2025-01-02"))
        val info = VodInfo(null, null, null, null, null, null, listOf(episode))
        val dir = folder.newFolder()
        val first = LookupDisk(dir)
        val cache = VodInfoDiskCache(first)
        cache.save("id", info, source, Long.MAX_VALUE)
        val saved = requireNotNull(first.read("xtream:id", 0))
        assertFalse(saved.value.contains("private-"))
        cache.save("unsafe", info.copy(cover = episode.url), source, Long.MAX_VALUE)
        assertNull(first.read("xtream:unsafe", 0))
        first.cache.shutdown()
        val second = LookupDisk(dir)
        val restored = VodInfoDiskCache(second).read("id") { "rebuilt/${it.id}" }
        assertEquals(episode.copy(url = "rebuilt/12"), restored?.value?.episodes?.single())
        second.cache.shutdown()
    }
}
