package com.nuvio.tv.core.playbackqueue

import org.junit.Assert.*
import org.junit.Test

@org.junit.runner.RunWith(org.junit.runners.Parameterized::class)
class PlaybackQueueTest(private val remote: Boolean) {
    companion object {
        @JvmStatic @org.junit.runners.Parameterized.Parameters(name = "remote={0}")
        fun destinations() = listOf(false, true)
    }

    private fun dispatch(initial: PlaybackQueue, operation: RemoteOperation, action: QueueAction? = null): PlaybackQueue {
        var state = initial
        val proof = ConnectIdentity("https://fixture.invalid", "account", "profile", "tv", setOf("phone"))
        val receiver = ConnectDestination({ state }, { change -> change(state).also { state = it } }, { proof }, { 1L },
            object : RemotePlayer {
                override fun stop(instance: String) = error("unexpected stop")
                override fun setPaused(instance: String, paused: Boolean) = error("unexpected pause")
                override fun seek(instance: String, positionMs: Long) = error("unexpected seek")
            })
        val session = requireNotNull(receiver.attach("phone", CONNECT_MAJOR).session)
        val request = RemoteCommand(session = session, epoch = receiver.epoch, id = PlaybackQueue.uuid(), operation = operation,
            action = action, revision = initial.queueRevision, instance = initial.current?.instance, stateRevision = initial.revision)
        val reply = receiver.command("phone", request)
        assertTrue(reply.result, reply.result in setOf("applied", "pending"))
        receiver.disconnect(session)
        return state
    }

    private fun PlaybackQueue.add(action: QueueAction, next: Boolean): PlaybackQueue =
        if (remote) dispatch(this, if (next) RemoteOperation.PLAY_NEXT else RemoteOperation.ENQUEUE, action) else enqueue(action, next)

    private val office = episode("Office", 4, 3)
    private val frasier = episode("Frasier", 3, 2)
    private val sein = episode("Seinfeld", 2, 5)
    private val film = QueueAction(QueueMedia("movie", "movie1", "movie1", "Movie"))
    private val shuffle = sein.copy(mode = QueueMode.SHUFFLE)
    private val mixA = episode("MixA", 1).copy(mode = QueueMode.MIX)
    private val mixB = episode("MixB", 1).copy(mode = QueueMode.MIX)
    private fun episode(name: String, ep: Int, season: Int = 1) =
        QueueAction(QueueMedia("series", name, "$name:$season:$ep", name, season, ep))
    private fun play(q: PlaybackQueue, a: QueueAction, next: QueueMedia? = null): PlaybackQueue {
        val prepared = if (remote) dispatch(q, RemoteOperation.PLAY_NOW, a) else q.playNow(a)
        return prepared.started(prepared.pending!!.token, a.media, next)
    }
    private fun boundary(q: PlaybackQueue, expected: QueueAction, next: QueueMedia? = null): PlaybackQueue {
        val reserved = if (remote) dispatch(q, RemoteOperation.NEXT) else q.advance(q.current!!.instance, allowGenerator = true)
        val launch = requireNotNull(reserved.pending)
        assertEquals(expected.media, launch.action.media)
        return reserved.started(launch.token, expected.media, next)
    }

    @Test fun aQueuedEpisodesReturnToOfficeAnchor() {
        val next = episode("Office", 5, 3)
        val start = play(PlaybackQueue(), office, next.media)
        val p = boundary(boundary(start.add(frasier,false).add(sein,false), frasier), sein)
        assertEquals(start.continuation, p.continuation)
        assertEquals(next.media, boundary(p, next).current!!.media)
    }

    @Test fun bQueuedMoviesPreserveShuffle() {
        val next = episode("Seinfeld", 5)
        val start = play(PlaybackQueue(), shuffle, next.media)
        val p = boundary(boundary(start.add(film,false).add(film,false), film), film)
        assertEquals(start.continuation, p.continuation)
        boundary(p, next)
    }

    @Test fun cQueuedEpisodePreservesMix() {
        val next = episode("MixA", 2)
        val start = play(PlaybackQueue(), mixA, next.media)
        val p = boundary(start.add(frasier,false), frasier)
        assertEquals(start.continuation, p.continuation)
        boundary(p,next)
    }

    @Test fun dNewShuffleStartsOneItemBeforeQueuedMovie() {
        val simpsons = episode("Simpsons",1).copy(mode=QueueMode.SHUFFLE)
        val next = episode("Simpsons",2)
        val start = play(PlaybackQueue(),shuffle).add(frasier,false).add(simpsons,false).add(film,false)
        val p = boundary(boundary(start,frasier),simpsons,next.media)
        assertNotEquals(start.continuation!!.generation,p.continuation!!.generation)
        boundary(boundary(p,film),next)
    }

    @Test fun eMixReplacementSurvivesSubsequentIndividualEpisode() {
        val next = episode("MixB",2)
        val start = play(PlaybackQueue(),mixA).add(film,false).add(mixB,false).add(frasier,false)
        val p = boundary(boundary(boundary(start,film),mixB,next.media),frasier)
        assertEquals(mixB,p.continuation!!.action)
        boundary(p,next)
    }

    @Test fun fConsecutiveModesYieldOneItemEach() {
        val final = office.copy(mode=QueueMode.SHUFFLE)
        val next = episode("Office",5,3)
        var p = play(PlaybackQueue(),film).add(shuffle,false).add(mixA,false).add(final,false)
        for (mode in listOf(shuffle,mixA,final)) p=boundary(p,mode,next.media)
        assertEquals(final,p.continuation!!.action)
        assertTrue(p.entries.isEmpty())
        boundary(p,next)
    }

    @Test fun gMoviePlayNowEndsUnderlyingShuffle() {
        val p = boundary(play(PlaybackQueue(),shuffle).add(frasier,false).add(sein,false),frasier)
        val replaced=play(p,film)
        assertNull(replaced.continuation)
        assertEquals(sein,replaced.entries.single().action)
        assertNull(boundary(replaced,sein).continuation)
        assertEquals(replaced,replaced.advance(p.current!!.instance,true))
    }

    @Test fun hImmediateEpisodeEstablishesNewSequence() {
        val next=episode("Office",5,3)
        val p=play(play(PlaybackQueue(),mixA).add(film,false),office,next.media)
        val after=boundary(p,film)
        assertEquals(office.media,after.continuation!!.anchor)
        assertNull(after.advance(after.current!!.instance,false).pending)
        boundary(after,next)
    }

    @Test fun iLocalAndRemoteHaveIndependentPlayback() {
        val tv=play(PlaybackQueue(),shuffle).add(frasier,false)
        val phone=play(PlaybackQueue(),film)
        assertNull(phone.continuation)
        assertEquals(shuffle,tv.continuation!!.action)
        val remote=play(tv,film)
        assertNull(remote.continuation)
        assertEquals(phone.current!!.media,remote.current!!.media)
        assertNotEquals(phone.current!!.instance,remote.current!!.instance)
    }

    @Test fun orderedMixProgressCommitsOnlyWithTheSelectedFirstFrame() {
        val launch = PlaybackQueue().playNow(mixA, "mix")
        val point = OrderedMixPoint("show", office.media, false)
        val prepared = launch.selected("mix", office.media, point)
        assertNull(prepared.failed("mix").continuation)
        val playing = prepared.started("mix", office.media)
        assertEquals(point, playing.continuation?.orderedShows?.get("show"))
        val queued = playing.enqueue(film, false).advance("mix", true)
        val interrupted = queued.started(requireNotNull(queued.pending).token, film.media)
        assertEquals(point, interrupted.continuation?.orderedShows?.get("show"))
    }

    @Test fun aRecoveredPlayingItemRequiresAnExplicitResume() {
        val before = play(PlaybackQueue(), mixA).enqueue(film, false)
        val parked = before.recover()
        assertNull(parked.current)
        assertNull(parked.pending)
        assertEquals(before.current, parked.suspended)
        val resume = parked.resumePrevious()
        val restored = resume.started(requireNotNull(resume.pending).token, requireNotNull(before.current).media)
        assertEquals(mixA, restored.continuation?.action)
        assertTrue(restored.parked)
        assertEquals(parked.entries, restored.entries)
        assertNull(restored.stop().suspended)
    }

    @Test fun failedReplacementCanRetryOrRestoreWithoutLosingQueueOrMix() {
        val playing = play(PlaybackQueue(), mixA).enqueue(film, false, "head")
        val failed = playing.playNow(office, "failed").failed("failed")
        val retry = failed.retry()
        assertNotEquals("failed", retry.pending?.token)
        assertEquals(office, retry.pending?.action)
        val restore = failed.resumePrevious()
        val recovered = restore.started(requireNotNull(restore.pending).token, requireNotNull(playing.current).media)
        assertEquals(playing.entries, recovered.entries)
        assertEquals(playing.continuation?.anchor, recovered.continuation?.anchor)
        assertEquals(mixA, recovered.continuation?.action)
        assertEquals(recovered, recovered.started("failed", office.media))
    }

    @Test fun skippingFailedHeadReservesTheNextEntryWithoutConsumingIt() {
        val started = PlaybackQueue().enqueue(film, false, "a").enqueue(office, false, "b").startQueue("one")
        val skipped = started.failed("one").remove("a")
        assertEquals("b", skipped.pending?.entryId)
        assertEquals("b", skipped.entries.single().id)
        assertEquals(skipped, skipped.started("one", film.media))
    }

    @Test fun headReservationIsRevokedByReorderStopOrFailure() {
        val q=play(PlaybackQueue(),shuffle).enqueue(film,false,"a").enqueue(mixA,false,"b")
        val staged=q.advance(q.current!!.instance,false,"reserved")
        assertEquals(staged,staged.advance(requireNotNull(q.current).instance,false))
        for (cancelled in listOf(staged.move("b","a"),staged.stop(),staged.failed("reserved"),staged.recover())) {
            assertEquals(cancelled,cancelled.started("reserved",film.media))
            assertEquals(2,cancelled.entries.size)
        }
        assertEquals(q.continuation,staged.failed("reserved").continuation)
        assertNull(q.stop().current)
        assertTrue(q.stop().parked)
    }

    @Test fun selectedGeneratorAndDuplicateBoundaryAreBoundToTheReservation() {
        val q = play(PlaybackQueue(), office).enqueue(mixB, false).advanceAfterCurrent()
        val ticket = requireNotNull(q.pending).token
        val resolved = q.selected(ticket, sein.media)
        assertEquals(resolved, resolved.started(ticket, film.media))
        val playing = resolved.started(ticket, sein.media)
        assertEquals(mixB, playing.continuation?.action)
        assertEquals(playing, playing.started(ticket, film.media))
        assertTrue(playing.entries.isEmpty())
    }

    @Test fun pinnedFailureCanOnlyBeReplacedThroughAnExplicitChoice() {
        val pin = SourcePin("provider", "deadbeef", 3)
        val q = PlaybackQueue().enqueue(film.copy(pin = pin), false, "first").startQueue("initial").failed("initial")
        assertEquals(pin, q.entries.single().action.pin)
        assertEquals(q, q.chooseAnotherSource("obsolete"))
        val changed = q.chooseAnotherSource("first")
        assertTrue(requireNotNull(changed.pending).action.chooseSource)
        assertNull(changed.entries.single().action.pin)
        assertEquals(changed, changed.started("initial", film.media))
    }

    @Test fun sameEpisodeQueuedTwiceDoesNotOverwriteTheGeneratorCheckpoint() {
        val next = episode("Office", 5, 3).media
        val q = boundary(play(PlaybackQueue(), office, next).enqueue(office, false), office)
        assertEquals(next, q.checkpoint(requireNotNull(q.current).instance, null).continuation?.next)
    }

    @Test fun payloadRoundTripPreservesOrderAndNeverResumesPendingPlayback() {
        val json = kotlinx.serialization.json.Json
        val q = play(PlaybackQueue(), office).enqueue(film, false).advanceAfterCurrent()
        val recovered = json.decodeFromString<PlaybackQueue>(json.encodeToString(PlaybackQueue.serializer(), q)).recover()
        assertEquals(q.entries, recovered.entries)
        assertNull(recovered.current)
        assertNull(recovered.pending)
        assertTrue(recovered.parked)
        assertNull(catalogQueueMedia("movie", "https://account.example/item?token=secret", "film", "Movie"))
    }

    private fun PlaybackQueue.advanceAfterCurrent() = advance(requireNotNull(current).instance, true)

    @Test fun emptyingAPausedQueueLetsNewItemsPlayAtTheEndOfTheCurrentEpisode() {
        val parked = PlaybackQueue().enqueue(film, false, "old").stop()
        for (empty in listOf(parked.clear(), parked.remove("old"), PlaybackQueue(parked = true))) {
            val playing = play(empty, office).add(frasier, false)
            assertFalse(playing.parked)
            assertEquals(frasier, playing.advance(playing.current!!.instance, false).pending?.action)
        }
        assertFalse(PlaybackQueue(parked = true).recover().parked)
        assertTrue(play(parked, office).add(frasier, false).parked)
    }

    @Test fun idleAndParkedQueuesRequireExplicitStart() {
        val idle=PlaybackQueue().enqueue(film,true,"1").enqueue(frasier,true,"2")
        assertNull(idle.pending)
        assertEquals(listOf("2","1"),idle.entries.map { it.id })
        val stopped=play(idle.stop(),office)
        assertNull(stopped.advance(stopped.current!!.instance,false).pending)
        val resumed=stopped.startQueue("resume").started("resume",frasier.media)
        assertFalse(resumed.parked)
        assertEquals(stopped.continuation,resumed.clear().continuation)
    }
}

