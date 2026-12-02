package com.nuvio.tv.core.playbackqueue

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID

class ConnectProtocolTest {
    private var now = 1000L
    private var directory: ConnectIdentity? = ConnectIdentity("https://account.example.test", "subject", "profile-proof",
        "tv", setOf("phone", "tablet"))
    private val movie = QueueAction(QueueMedia("movie", "tt1", "tt1", "First film"))
    private var state = PlaybackQueue().playNow(movie, "first").started("first", movie.media)
    private val calls = mutableListOf<String>()
    private val receiver = ConnectDestination({ state }, { change -> change(state).also { state = it } }, { directory }, { now },
        object : RemotePlayer {
            override fun sources(ticket: String) = listOf(RemoteSource("choice", "Source 1"))
            override fun selectSource(ticket: String, id: String) = id == "choice" && calls.add("source=" + ticket)
            override fun stop(instance: String) = calls.add("stop")
            override fun setPaused(instance: String, paused: Boolean) = calls.add("pause=$paused")
            override fun seek(instance: String, positionMs: Long) = calls.add("seek=$positionMs")
        })
    private fun attach(key: String) = requireNotNull(receiver.attach(key, CONNECT_MAJOR).session)
    private fun cmd(session: String, op: RemoteOperation) = RemoteCommand(session = session, epoch = receiver.epoch,
        id = UUID.randomUUID().toString(), operation = op, revision = state.queueRevision, stateRevision = state.revision, instance = state.current?.instance)

    @Test fun observingAndDisconnectingDoesNotTouchPlayback() {
        val before = state
        val phone = attach("phone")
        val tablet = attach("tablet")
        assertEquals("First film", receiver.command("phone", cmd(phone, RemoteOperation.SNAPSHOT)).snapshot?.current?.title)
        receiver.disconnect(phone)
        assertEquals(before, state)
        assertTrue(calls.isEmpty())
        assertEquals("ok", receiver.command("tablet", cmd(tablet, RemoteOperation.SNAPSHOT)).result)
        assertEquals("denied", receiver.command("phone", cmd(phone, RemoteOperation.STOP)).result)
    }

    @Test fun concurrentControllersSerializeAndReplaysDoNotRepeatEffects() {
        val a = attach("phone")
        val b = attach("tablet")
        val clear = cmd(b, RemoteOperation.CLEAR)
        val append = cmd(a, RemoteOperation.ENQUEUE).copy(action = movie)
        assertEquals("applied", receiver.command("phone", append).result)
        assertEquals("applied", receiver.command("phone", append).result)
        assertEquals("collision", receiver.command("phone", append.copy(operation = RemoteOperation.PLAY_NEXT)).result)
        assertEquals("stale", receiver.command("tablet", clear).result)
        val pause = cmd(b, RemoteOperation.SET_PAUSED).copy(paused = true)
        receiver.command("tablet", pause)
        receiver.command("tablet", pause)
        assertEquals(listOf("pause=true"), calls)
        assertEquals(1, state.entries.size)
    }

    @Test fun identityChangesLockExpiryAndUnenrolledKeysHideAllMetadata() {
        val original = requireNotNull(directory)
        for (bad in listOf(original.copy(issuer = "https://other.test"), original.copy(subject = "other"),
            original.copy(profile = "other"), null, original.copy(generation = 2),
            original.copy(approvedKeys = emptySet()), original.copy(localKey = "replacement"))) {
            directory = original
            val phone = attach("phone")
            directory = bad
            val response = receiver.command("phone", cmd(phone, RemoteOperation.SNAPSHOT))
            assertEquals("denied", response.result)
            assertNull(response.snapshot)
            receiver.disconnect(phone)
        }
        directory = original
        val phone = attach("phone")
        now += 86_400_000
        assertNull(receiver.command("phone", cmd(phone, RemoteOperation.SNAPSHOT)).snapshot)
        assertNull(receiver.attach("unknown", CONNECT_MAJOR).snapshot)
        assertNull(receiver.attach("phone", CONNECT_MAJOR + 1).snapshot)
        assertTrue(calls.isEmpty())
    }

    @Test fun remotePlayNextRequiresDestinationPlaybackConfirmation() {
        val phone = attach("phone")
        receiver.command("phone", cmd(phone, RemoteOperation.PLAY_NEXT).copy(action = movie))
        val next = cmd(phone, RemoteOperation.NEXT)
        assertEquals("pending", receiver.command("phone", next).result)
        val ticket = requireNotNull(state.pending).token
        assertEquals(1, state.entries.size)
        assertEquals("first", state.current?.instance)
        state = state.failed(ticket)
        assertEquals(1, state.entries.size)
        assertEquals("first", state.current?.instance)
        assertTrue(calls.isEmpty())
    }

    @Test fun sourceChoiceUsesPendingTicketAndCannotReplayAfterReplacement() {
        val phone = attach("phone")
        state = state.playNow(movie, "launch")
        val offered = receiver.observe(phone, "phone").snapshot!!.sources.single()
        val choose = cmd(phone, RemoteOperation.CHOOSE_SOURCE).copy(entry = offered.id)
        assertEquals("pending", receiver.command("phone", choose).result)
        assertEquals("pending", receiver.command("phone", choose).result)
        state = state.playNow(movie, "new")
        assertEquals("stale", receiver.command("phone", choose.copy(id = UUID.randomUUID().toString())).result)
        assertEquals(listOf("source=launch"), calls)
    }

    @Test fun scrubThenSkipUsesTheLatestTargetWhilePreviousSamplesAreInFlight() {
        val session = attach("phone")
        val sample = receiver.observe(session, "phone").snapshot!!.copy(playback = RemotePlayback(
            position = 10_000, duration = 600_000, canSeek = true))
        val tracker = ControllerTimeline(sample)
        val scrub = cmd(session, RemoteOperation.SEEK).copy(positionMs = 300_000)
        tracker.request(scrub)
        val lagging = tracker.receive(null, "changed", sample) { null }
        val skip = cmd(session, RemoteOperation.SEEK).copy(positionMs = remoteSeekTarget(lagging.playback, 30_000, true))
        assertEquals(330_000L, tracker.request(skip).playback.position)
        val earlier = sample.copy(playback = sample.playback.copy(position = 300_000))
        assertEquals(330_000L, tracker.receive(scrub, "applied", earlier) { null }.playback.position)
        val actual = sample.copy(playback = sample.playback.copy(position = 329_900))
        assertEquals(actual, tracker.receive(skip, "applied", actual) { null })
        tracker.request(scrub)
        assertEquals(actual, tracker.receive(scrub, "unavailable", null) { null })
        tracker.request(skip)
        val changed = sample.copy(instance = "next")
        assertEquals(changed, tracker.receive(null, "changed", changed) { null })
        assertNotNull(receiver.command("phone", scrub).snapshot)
    }

    @Test fun indexPreservesChannelWireKeysAndHandlesPlaylistChangesAndDuplicates() {
        val channel = com.nuvio.tv.livetv.model.LiveChannel("channel-1", "s", "source", "One", null, null, null,
            "g", "Group", 1, "https://example.invalid/fixture")
        val index = ConnectChannelIndex()
        val key = connectChannelKey(channel.key)
        assertEquals("cabc7dd78d06806068a153f26952f6560b16c60757ab38b8ee84628743c3501e", key)
        assertEquals(channel, index.find(listOf(channel), key))
        assertNull(index.find(listOf(channel, channel.copy(name = "Duplicate")), key))
        assertNull(index.find(emptyList(), key))
    }

    @Test fun framesRejectOversizeTruncationAndInvalidUtf8() {
        val out = ByteArrayOutputStream()
        ConnectFrames.write(out, "Queue 🎬")
        assertEquals("Queue 🎬", ConnectFrames.read(ByteArrayInputStream(out.toByteArray())))
        for (bad in listOf(byteArrayOf(0,1,0,1), byteArrayOf(0,0,0,1), byteArrayOf(0,0,0,1,0xff.toByte()))) {
            assertTrue(runCatching { ConnectFrames.read(ByteArrayInputStream(bad)) }.isFailure)
        }
    }
}
