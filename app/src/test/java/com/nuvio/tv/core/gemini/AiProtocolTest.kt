package com.nuvio.tv.core.gemini

import com.nuvio.tv.livetv.sports.GeminiSportsAnswer
import kotlinx.serialization.json.*
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class AiProtocolTest {
    @Test fun eachProviderUsesItsOwnEndpointAndCredentialHeader() {
        val destinations = mapOf(
            AiProvider.GEMINI to ("generativelanguage.googleapis.com" to "x-goog-api-key"),
            AiProvider.CLAUDE to ("api.anthropic.com" to "x-api-key"),
            AiProvider.OPENAI to ("api.openai.com" to "Authorization"),
            AiProvider.GROK to ("api.x.ai" to "Authorization")
        )
        for ((provider, destination) in destinations) {
            val request = AiPrompt("Find a film", 1000, "Return JSON", json = true)
                .request(AiCredential(provider, "test-only"))
            assertEquals(destination.first, request.url.host)
            val auth = if (destination.second == "Authorization") "Bearer test-only" else "test-only"
            assertEquals(auth, request.header(destination.second))
            val body = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            assertFalse(body.contains("test-only"))
            assertTrue(body.contains("Find a film"))
            assertFalse(Json.parseToJsonElement(body).jsonObject.containsKey("tools"))
            val search = AiPrompt("Look up the fixture", 1600, search = true).request(AiCredential(provider, "test-only"))
            val payload = Json.parseToJsonElement(Buffer().also { search.body!!.writeTo(it) }.readUtf8()).jsonObject
            assertEquals(1, payload.getValue("tools").jsonArray.size)
        }
    }

    @Test fun responsesRenderOnlyProviderCitationsAndRespectUnicodeOffsets() {
        val raw = """{"status":"completed","output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"🎬 See [1]","annotations":[{"type":"url_citation","start_index":6,"end_index":9,"url":"https://example.org/film","title":"Source"}]}]}]}"""
        for (provider in listOf(AiProvider.OPENAI, AiProvider.GROK)) {
            val reply = AiReply(provider, raw)
            val citation = reply.parts.single().citations.single()
            assertEquals("[1]", reply.text().substring(citation.start, citation.end))
            assertTrue(GeminiSportsAnswer.cited(reply).contains("href='https://example.org/film'"))
            val untrusted = AiReply(provider, raw.replace("https://example.org/film", "javascript:example"))
            assertThrows(IOException::class.java) { GeminiSportsAnswer.cited(untrusted) }
        }
    }

    @Test fun claudeUsesOnlyVisibleTextAndWebCitationsAndRejectsTruncation() {
        val raw = """{"stop_reason":"end_turn","content":[{"type":"thinking","thinking":"hidden"},{"type":"text","text":"Sourced fact","citations":[{"type":"web_search_result_location","url":"https://example.org/report","title":"Report"}]}]}"""
        val reply = AiReply(AiProvider.CLAUDE, raw)
        assertEquals("Sourced fact", reply.text())
        assertEquals("Report", reply.parts.single().citations.single().title)
        assertThrows(IOException::class.java) { AiReply(AiProvider.CLAUDE, raw.replace("end_turn", "max_tokens")).text() }
    }
}
