package com.nuvio.tv.data.privatehome

import com.nuvio.tv.data.remote.dto.StreamDto
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class PrivateAddonClientTest {
    @Test fun `closing the dialog cancels active calls off the disposing thread`() {
        val client = PrivateAddonClient()
        val started = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val cancelThread = AtomicReference<Thread>()
        val http = client.http.newBuilder()
            .eventListener(object : EventListener() {
                override fun canceled(call: Call) {
                    cancelThread.set(Thread.currentThread())
                    cancelled.countDown()
                }
            })
            .addInterceptor {
                started.countDown()
                cancelled.await(5, TimeUnit.SECONDS)
                throw java.io.IOException("Test call finished")
            }.build()
        val call = http.newCall(Request.Builder().url("https://fixture.invalid/").build())
        val worker = kotlin.concurrent.thread {
            try {
                call.execute().close()
            } catch (_: java.io.IOException) {
                // The interceptor never reaches the network.
            }
        }
        assertTrue(started.await(5, TimeUnit.SECONDS))
        client.close()
        assertTrue(cancelled.await(5, TimeUnit.SECONDS))
        worker.join(5000)
        assertTrue(call.isCanceled())
        assertNotSame(Thread.currentThread(), cancelThread.get())
    }

    @Test fun `only the chosen source receives lookups and no events are sent`() = runBlocking {
        MockWebServer().use { server ->
            fun reply(body: String) = server.enqueue(MockResponse().setBody(body))
            reply("""{"id":"synthetic","name":"Fixture","version":"1","resources":["meta","stream","player"],"catalogs":[{"id":"top","type":"movie","name":"Top"}]}""")
            reply("""{"metas":[{"id":"a/b","name":"Sample"}]}""")
            reply("""{"meta":{"id":"a/b","type":"movie","name":"Sample","videos":[{"id":"v:1"}]}}""")
            reply("""{"streams":[{"externalUrl":"https://example.test","behaviorHints":{"filename":"folder/Sample.720p.mkv"}},{"url":"https://host.test/clip.mp4","behaviorHints":{"proxyHeaders":{"request":{"Referer":"https://host.test/"}}}}]}""")
            PrivateAddonClient().use { client ->
                assertNull(client.http.cache)
                assertTrue(client.http.interceptors.isEmpty())
                val addon = client.manifest(server.url("/fixture?key=a%2Fb").toString())
                val item = client.page(addon, addon.catalogs.single(), 10).single()
                val video = client.details(addon, "movie", item.id!!)!!.videos!!.single()
                val candidates = client.streams(addon, "movie", video.id)
                assertEquals("Sample.720p.mkv", privateFilename(candidates))
                val stream = playableStreams(candidates).single()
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

    @Test fun `private search encodes a query and keeps detail lookup with the result source`() = runBlocking {
        MockWebServer().use { privateSource ->
            MockWebServer().use { otherSource ->
                val manifest = """{"id":"fixture","name":"Private","version":"1","resources":["meta"],"catalogs":[{"id":"find","type":"movie","name":"Find","extraRequired":["search"],"extraSupported":["skip"]}]}"""
                privateSource.enqueue(MockResponse().setBody(manifest))
                otherSource.enqueue(MockResponse().setBody(manifest))
                privateSource.enqueue(MockResponse().setBody("""{"metas":[{"id":"fixture/one","name":"Result"}]}"""))
                privateSource.enqueue(MockResponse().setBody("""{"meta":{"id":"fixture/one","type":"movie","name":"Result","description":"Private synopsis"}}"""))
                PrivateAddonClient().use { client ->
                    val selected = client.manifest(privateSource.url("/private?key=a%2Fb").toString())
                    client.manifest(otherSource.url("/other").toString())
                    val catalog = selected.catalogs.single()
                    val result = client.page(selected, catalog, 12, "Café / A+B & C").single()
                    assertEquals("Private synopsis", client.details(selected, catalog.apiType, result.id!!)!!.description)
                    assertEquals(1, otherSource.requestCount)
                    assertEquals("/private/manifest.json?key=a%2Fb", privateSource.takeRequest().path)
                    assertEquals("/private/catalog/movie/find/search=Caf%C3%A9%20%2F%20A%2BB%20%26%20C&skip=12.json?key=a%2Fb",
                        privateSource.takeRequest().path)
                    assertEquals("/private/meta/movie/fixture%2Fone.json?key=a%2Fb", privateSource.takeRequest().path)
                }
            }
        }
    }
}
