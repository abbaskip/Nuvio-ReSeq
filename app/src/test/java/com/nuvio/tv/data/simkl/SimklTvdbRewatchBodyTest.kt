package com.nuvio.tv.data.simkl

import com.nuvio.tv.core.tracking.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class SimklTvdbRewatchBodyTest {
    private fun episode(id: Long) = TrackingMediaReference(
        kind = TrackingMediaKind.ANIME, ids = TrackingExternalIds(imdb = "tt123"),
        episode = TrackingEpisode(season = 2, number = 3, tvdbId = id, numberingProvider = "tvdb")
    )

    @Test fun combinedPartsAndSeparateSessionsKeepTheirIdentities() {
        val entries = listOf(
            TrackingHistoryItem(episode(55), rewatchId = 12, isRewatch = true),
            TrackingHistoryItem(episode(56), rewatchId = 12, isRewatch = true),
            TrackingHistoryItem(episode(55), rewatchId = 13, isRewatch = true)
        )
        val shows = Json.parseToJsonElement(buildSimklHistoryMutationBody(entries)).jsonObject.getValue("shows").jsonArray
        assertEquals(listOf(12, 13), shows.map { it.jsonObject.getValue("rewatch_id").jsonPrimitive.int })
        val session = shows.first().jsonObject
        assertTrue(session.getValue("use_tvdb_anime_seasons").jsonPrimitive.boolean)
        assertEquals(listOf(55, 56), ids(session))
    }

    @Test fun removingOneRewatchDoesNotTargetCanonicalHistory() {
        val body = Json.parseToJsonElement(buildSimklRewatchRemovalBody(listOf(episode(55)), 12)).jsonObject
        val show = body.getValue("shows").jsonArray.single().jsonObject
        assertEquals(12, show.getValue("rewatch_id").jsonPrimitive.int)
        assertEquals(listOf(55), ids(show))
    }

    private fun ids(show: JsonObject) = show.getValue("seasons").jsonArray.single()
        .jsonObject.getValue("episodes").jsonArray.map {
            it.jsonObject.getValue("ids").jsonObject.getValue("tvdb").jsonPrimitive.int
        }
}
