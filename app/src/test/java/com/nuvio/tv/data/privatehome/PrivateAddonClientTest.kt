package com.nuvio.tv.data.privatehome

import com.nuvio.tv.data.remote.dto.StreamDto
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class PrivateAddonClientTest {
    @Test fun `only the chosen source receives lookups and no events are sent`() = runBlocking {
        MockWebServer().use { server ->
            fun reply(body: String) = server.enqueue(MockResponse().setBody(body))
            reply("""{"id":"synthetic","name":"Fixture","version":"1","resources":["meta","stream","player"],"catalogs":[{"id":"top","type":"movie","name":"Top"}]}""")
            reply("""{"metas":[{"id":"a/b","name":"Sample"}]}""")
            reply("""{"meta":{"id":"a/b","type":"movie","name":"Sample","videos":[{"id":"v:1"}]}}""")
            reply("""{"streams":[{"externalUrl":"https://example.test"},{"url":"https://host.test/clip.mp4","behaviorHints":{"proxyHeaders":{"request":{"Referer":"https://host.test/"}}}}]}""")
            PrivateAddonClient().use { client ->
                assertNull(client.http.cache)
                assertTrue(client.http.interceptors.isEmpty())
                val addon = client.manifest(server.url("/fixture?key=a%2Fb").toString())
                val item = client.page(addon, addon.catalogs.single(), 10).single()
                val video = client.videos(addon, "movie", item.id!!).single()
                val stream = client.streams(addon, "movie", video.id).single()
                assertEquals("https://host.test/clip.mp4", stream.url)
                assertEquals("https://host.test/", stream.headers["Referer"])
                assertEquals(4, server.requestCount)
                listOf("manifest", "catalog/movie/top/skip=10", "meta/movie/a%2Fb", "stream/movie/v:1").forEach {
                    assertEquals("/fixture/$it.json?key=a%2Fb", server.takeRequest().path)
                }
            }
        }
    }

    @Test fun `private playback accepts only direct network media`() {
        assertTrue(playableStreams(listOf(
            StreamDto(externalUrl = "https://host.test"),
            StreamDto(infoHash = "fake"),
            StreamDto(url = "intent://open"),
            StreamDto(url = "file:///local"),
            StreamDto(url = "content://other")
        )).isEmpty())
    }
}
