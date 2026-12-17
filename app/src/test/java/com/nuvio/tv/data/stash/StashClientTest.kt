package com.nuvio.tv.data.stash

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class StashClientTest {
    @Test fun onlyTheSelectedSceneRequestsCreditsAndUsesTheExistingSession() = runBlocking {
        MockWebServer().use { server ->
            val client = StashClient(StashConnection(server.url("/stash/").toString(), apiKey = "fixture-key"))
            assertFalse(StashQuery().body().contains("performers"))
            server.enqueue(MockResponse().setBody("""{"data":{"findScene":{"id":"one","details":"A sample",
                "studio":{"name":"Studio A"},"performers":[{"name":"A"},{"name":"B"}],"date":"2026-01-01",
                "tags":[{"name":"Demo"}],"files":[{"duration":123.5,"width":1920,"height":1080}]}}}"""))
            val scene = client.details("one")
            val request = server.takeRequest()
            assertEquals("/stash/graphql", request.path)
            assertEquals("fixture-key", request.getHeader("ApiKey"))
            val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
            assertEquals("one", body["variables"]!!.jsonObject["id"]!!.jsonPrimitive.content)
            assertTrue(body["query"]!!.jsonPrimitive.content.contains("findScene"))
            assertEquals("A sample", scene.details)
            assertEquals(listOf("A", "B"), scene.performers.map { it.name })
            assertEquals("Studio A", scene.studio?.name)
            assertEquals(1080, scene.files.single().height)
            server.enqueue(MockResponse().setBody("""{"data":{"findScene":{"id":"two"}}}"""))
            val empty = client.details("two")
            assertTrue(empty.performers.isEmpty())
            assertNull(empty.details)
            server.enqueue(MockResponse().setBody("""{"data":{"findScene":{"id":"other"}}}"""))
            assertTrue(runCatching { client.details("two") }.exceptionOrNull() is StashResponseFailure)
        }
    }

    @Test fun savedConnectionsSupportOldApiKeysAndNewPasswords() {
        val old = Json.decodeFromString<StashConnection>("""{"address":"http://nas/","apiKey":"old"}""")
        assertEquals("old", old.apiKey)
        assertTrue(old.username.isEmpty())
        val login = StashConnection("http://nas/", username = "user", password = "  pass!  ")
        val saved = Json.decodeFromString<StashConnection>(Json.encodeToString(login))
        assertEquals("user", saved.username)
        assertEquals("  pass!  ", saved.password)
        assertTrue(saved.apiKey.isEmpty())
        assertFalse(saved.toString().contains("pass!"))
        assertThrows(IllegalArgumentException::class.java) { StashConnection("nas", "key", "user", "pass") }
        assertThrows(IllegalArgumentException::class.java) { StashConnection("nas", username = "user") }
    }

    @Test fun formLoginUsesOnePrivateSessionForBrowsingArtworkAndVideo() = runBlocking {
        MockWebServer().use { server ->
            val client = StashClient(StashConnection(server.url("/stash/").toString(),
                username = "viewer+tv", password = " a&b=+ "))
            server.enqueue(MockResponse().setResponseCode(303).setHeader("Location", "/stash/")
                .addHeader("Set-Cookie", "session=abc; HttpOnly; Path=/stash/"))
            server.enqueue(MockResponse().setBody("""{"data":{"results":{"count":0,"items":[]}}}"""))
            server.enqueue(MockResponse().setBody("image"))
            server.enqueue(MockResponse().setBody("video"))
            client.browse(StashQuery())
            val login = server.takeRequest()
            assertEquals("POST", login.method)
            assertEquals("/stash/login", login.path)
            assertEquals("application/x-www-form-urlencoded", login.getHeader("Content-Type"))
            val fields = login.body.readUtf8().split('&').associate {
                it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8")
            }
            assertEquals(mapOf("username" to "viewer+tv", "password" to " a&b=+ "), fields)
            for (path in listOf("cover", "stream")) {
                val request = Request.Builder().url(server.url("/stash/$path")).build()
                client.http.newCall(request).execute().close()
            }
            for (path in listOf("graphql", "cover", "stream")) {
                val request = server.takeRequest()
                assertEquals("/stash/$path", request.path)
                assertEquals("session=abc", request.getHeader("Cookie"))
                assertNull(request.getHeader("ApiKey"))
            }
            val outside = Request.Builder().url(server.url("/outside")).build()
            assertThrows(StashAddressFailure::class.java) { client.http.newCall(outside).execute().close() }
            assertEquals(4, server.requestCount)
        }
    }

    @Test fun renewsExpiredSessionOnceAndPreservesRange() {
        MockWebServer().use { server ->
            val client = StashClient(StashConnection(server.url("/").toString(), username = "u", password = "p"))
            server.enqueue(MockResponse().addHeader("Set-Cookie", "session=one; Path=/"))
            server.enqueue(MockResponse().setBody("ok"))
            server.enqueue(MockResponse().setResponseCode(401))
            server.enqueue(MockResponse().addHeader("Set-Cookie", "session=two; Path=/"))
            server.enqueue(MockResponse().setResponseCode(206).setBody("ok"))
            val request = Request.Builder().url(server.url("/stream")).header("Range", "bytes=10-").build()
            client.http.newCall(request).execute().close()
            client.http.newCall(request).execute().use { assertEquals(206, it.code) }
            assertEquals("/login", server.takeRequest().path)
            assertEquals("session=one", server.takeRequest().getHeader("Cookie"))
            assertEquals("session=one", server.takeRequest().getHeader("Cookie"))
            assertEquals("/login", server.takeRequest().path)
            val retried = server.takeRequest()
            assertEquals("session=two", retried.getHeader("Cookie"))
            assertEquals("bytes=10-", retried.getHeader("Range"))
        }
    }

    @Test fun badLoginOrRedirectWithoutSessionFailsBeforeBrowsing() {
        MockWebServer().use { server ->
            val client = StashClient(StashConnection(server.url("/").toString(), username = "u", password = "p"))
            server.enqueue(MockResponse().setResponseCode(401))
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://example.org/login"))
            server.enqueue(MockResponse().setBody("<html>Login</html>"))
            repeat(3) {
                assertThrows(StashAuthFailure::class.java) { runBlocking { client.browse(StashQuery()) } }
                assertEquals("/login", server.takeRequest().path)
            }
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun acceptsLanAddressesAndRejectsPublicOrCredentialBearingUrls() {
        assertEquals("http://192.168.1.50:9999/", stashAddress(" 192.168.1.50:9999 ").toString())
        assertEquals("http://nas.local:9999/", stashAddress("nas.local").toString())
        assertEquals("http://nas.local/", stashAddress("http://nas.local").toString())
        assertEquals("https://nas.local/stash/", stashAddress("https://nas.local/stash/graphql/").toString())
        assertEquals("http://[fd00::1]:9999/", stashAddress("[fd00::1]:9999").toString())
        for (bad in listOf("8.8.8.8:9999", "http://[2001:db8::1]", "http://user:pw@nas", "nas?key=x", "nas#fragment", "file:///tmp")) {
            assertThrows(IllegalArgumentException::class.java) { stashAddress(bad) }
        }
    }

    @Test fun readsScenesAndSendsSearchOnlyInVariables() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""
                {"data":{"results":{"count":42,"items":[
                  {"id":"7","title":null,"files":[{"basename":"video.mp4"}],
                   "paths":{"screenshot":"/stash/cover","stream":"/stash/video?apikey=secret&file=1"}}
                ]}}}
            """.trimIndent()))
            val client = StashClient(StashConnection(server.url("/stash/").toString(), "secret"))
            val search = "Quoted \"word\""
            val result = client.browse(StashQuery(search = search, page = 2))
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/stash/graphql", request.path)
            assertEquals("secret", request.getHeader("ApiKey"))
            val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
            val query = body.getValue("query").jsonPrimitive.content
            assertTrue(query.contains("findScenes("))
            assertFalse(query.contains("Quoted"))
            val filter = body.getValue("variables").jsonObject.getValue("filter").jsonObject
            assertEquals(search, filter.getValue("q").jsonPrimitive.content)
            assertEquals("2", filter.getValue("page").jsonPrimitive.content)
            assertEquals("36", filter.getValue("per_page").jsonPrimitive.content)
            assertEquals(42, result.count)
            val item = result.items.single()
            assertEquals("video.mp4", item.label)
            assertEquals(server.url("/stash/video?file=1").toString(), client.mediaUrl(item.paths?.stream))
            assertEquals(server.url("/stash/cover").toString(), client.mediaUrl(item.paths?.screenshot))
        }
    }

    @Test fun browsesFoldersAndScopesSceneRequestsToSelectedFolder() {
        for (section in listOf(StashSection.PERFORMERS, StashSection.STUDIOS, StashSection.TAGS)) {
            val listing = StashQuery(section).body()
            assertTrue(listing.contains("find" + section.field.replaceFirstChar { it.uppercaseChar() } + "("))
            assertTrue(listing.contains("items: ${section.field}"))
            assertFalse(listing.contains("scene_filter"))
            val body = StashQuery(folder = StashFolder(section, "17", "private")).body()
            assertFalse(body.contains("private"))
            val criteria = Json.parseToJsonElement(body).jsonObject.getValue("variables").jsonObject
                .getValue("criteria").jsonObject.getValue(section.field).jsonObject
            assertEquals("[\"17\"]", criteria.getValue("value").toString())
            assertEquals("INCLUDES", criteria.getValue("modifier").jsonPrimitive.content)
        }
    }

    @Test fun mediaRequestsStayOnTheSameServerAndCannotRedirectWithTheKey() {
        MockWebServer().use { server ->
            val client = StashClient(StashConnection(server.url("/stash/").toString(), "secret"))
            assertNull(client.mediaUrl("https://other.local/stash/stream"))
            assertNull(client.mediaUrl("//other.local/stash/cover"))
            assertNull(client.mediaUrl("../outside"))
            assertNull(client.mediaUrl(null))
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/outside"))
            val request = Request.Builder().url(server.url("/stash/stream")).header("Range", "bytes=20-").build()
            client.http.newCall(request).execute().use { assertEquals(302, it.code) }
            val video = server.takeRequest()
            assertEquals("secret", video.getHeader("ApiKey"))
            assertEquals("bytes=20-", video.getHeader("Range"))
            assertThrows(StashAddressFailure::class.java) {
                client.http.newCall(request.newBuilder().url(server.url("/outside")).build()).execute().close()
            }
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun rejectsAuthFailuresAndInvalidRepliesButAcceptsEmptyLibraries() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(401))
            server.enqueue(MockResponse().setBody("""{"errors":[{"message":"unauthorized"}]}"""))
            server.enqueue(MockResponse().setBody("<html>Sign in</html>"))
            server.enqueue(MockResponse().setBody("""{"data":{"results":{"count":0,"items":[]}}}"""))
            val client = StashClient(StashConnection(server.url("/").toString(), ""))
            fun browse() = runBlocking { client.browse(StashQuery()) }
            assertThrows(StashAuthFailure::class.java) { browse() }
            assertThrows(StashAuthFailure::class.java) { browse() }
            assertThrows(StashResponseFailure::class.java) { browse() }
            assertTrue(browse().items.isEmpty())
            assertNull(server.takeRequest().getHeader("ApiKey"))
        }
    }
}
