package com.nuvio.tv.core.playbackqueue

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID

class ConnectProtocolTest {
    private var now = 1000L
    private var directory: VerifiedDirectory? = VerifiedDirectory("https://account.example.test", "subject", "profile-proof",
        "tv", setOf("tv", "phone", "tablet"), setOf("phone", "tablet"), now, now + 3600000L, true)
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
    private fun attach(key: String) = requireNotNull(receiver.attach(key, 1).session)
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
            original.copy(profile = "other"), original.copy(unlocked = false), original.copy(activeKeys = setOf("tv")),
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
        now += 900000
        assertNull(receiver.command("phone", cmd(phone, RemoteOperation.SNAPSHOT)).snapshot)
        assertNull(receiver.attach("unknown", 1).snapshot)
        assertNull(receiver.attach("phone", 2).snapshot)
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

    @Test fun framesRejectOversizeTruncationAndInvalidUtf8() {
        val out = ByteArrayOutputStream()
        ConnectFrames.write(out, "Queue 🎬")
        assertEquals("Queue 🎬", ConnectFrames.read(ByteArrayInputStream(out.toByteArray())))
        for (bad in listOf(byteArrayOf(0,1,0,1), byteArrayOf(0,0,0,1), byteArrayOf(0,0,0,1,0xff.toByte()))) {
            assertTrue(runCatching { ConnectFrames.read(ByteArrayInputStream(bad)) }.isFailure)
        }
    }
}
