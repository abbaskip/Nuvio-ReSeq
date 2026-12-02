package com.nuvio.tv.data.cw

import com.nuvio.tv.domain.model.WatchProgress
import org.junit.Assert.*
import org.junit.Test

class CwCardPublicationTest {
    @Test fun previouslySettledOfferReplacesTheSeriesChoiceAfterAPauseWasRemoved() {
        val publication = CwCardPublication()
        val watch = WatchProgress("show", "series", "The Office", null, null, null,
            "show:7:3", 7, 3, null, 100, 100, 1000)
        val verified = CwMember(progress = watch, nextUp = watch.seriesChoice().copy(
            videoId = "show:7:4", season = 7, episode = 4, chooseEpisode = false))
        val state = CwProjection(profileId = 1, source = "MDBLIST", members = mapOf("show" to verified))
        val original = publication.settle(state, state.lease, setOf("show"))
        publication.committed(original, state.lease, setOf("show"))
        val pending = original.copy(presentedMembers = mapOf("show" to verified.copy(nextUp = watch.seriesChoice())))
        assertEquals(verified, publication.settle(pending, pending.lease, setOf("show")).forPresentation().members["show"])
    }

    @Test fun correctedEpisodeCanSettleEvenWhenTheRawWatchHasNotChanged() {
        val publication = CwCardPublication()
        val raw = WatchProgress("show", "series", "The Office", null, null, null, "show:7:2", 7, 2, null, 100, 100, 4000)
        val member = CwMember(progress = raw, nextUp = raw.seriesChoice().copy(videoId = "show:6:23",
            season = 6, episode = 23, chooseEpisode = false))
        val state = CwProjection(profileId = 1, source = "NUVIO_SYNC", members = mapOf("show" to member))
        val old = publication.settle(state, state.lease, setOf("show"))
        publication.committed(old, old.lease, setOf("show"))
        val corrected = member.copy(nextUp = member.nextUp!!.copy(videoId = "show:7:3", season = 7, episode = 3))
        val updated = old.copy(members = mapOf("show" to corrected))
        assertEquals(corrected, publication.settle(updated, updated.lease, setOf("show")).forPresentation().members["show"])
    }
    @Test fun positiveFinishedSeriesEvidenceClearsAnAlreadySettledCardWithoutChangingHistory() {
        for (preference in listOf(null, false, true)) {
            val owner = CwCardPublication()
            val watched = WatchProgress("show", "series", "Show", null, null, null,
                "show:1:1", 1, 1, "Episode 1", 100, 100, 1000)
            val member = CwMember(progress = watched, nextUp = watched.seriesChoice().copy(
                videoId = "show:1:2", episode = 2, chooseEpisode = false), changedAtRevision = 1)
            val initial = CwProjection(profileId = 1, source = "TRAKT", revision = 1,
                members = mapOf("show" to member))
            val lease = preference?.let { owner.beginNextUp(initial.lease, it) } ?: initial.lease
            val shown = owner.settle(initial, lease, setOf("show"))
            owner.committed(shown, lease, setOf("show"))
            assertNotNull(shown.forPresentation().members.getValue("show").nextUp)
            val finished = shown.copy(revision = 2,
                members = mapOf("show" to member.copy(nextUp = null, changedAtRevision = 2)))
            val result = owner.settle(finished, finished.lease, setOf("show"))
            assertEquals(initial.completed, result.completed)
            assertEquals(watched, result.members.getValue("show").progress)
            assertNull(result.forPresentation().members.getValue("show").nextUp)
        }
    }
}
