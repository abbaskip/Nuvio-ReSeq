package com.nuvio.tv.core.playbackqueue

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID
import com.nuvio.tv.ui.screens.player.ownsBoundary
import com.nuvio.tv.ui.screens.player.queuedEpisodePrompt
import com.nuvio.tv.ui.screens.player.stopAtBoundary

class ConnectProtocolTest {
    private var now = 1000L
    private var directory: ConnectIdentity? = ConnectIdentity("https://account.example.test", "subject", "profile-proof",
        "tv", setOf("phone", "tablet"))
    private val movie = QueueAction(QueueMedia("movie", "tt1", "tt1", "First film"))
    private var state = PlaybackQueue().playNow(movie, "first").started("first", movie.media)
    private val calls = mutableListOf<String>()
    private var nextEpisode: QueueMedia? = null
    private var approved = false
    private var external: OtherMedia? = null
    private var overlay: RemoteOverlay? = null
    private val receiver = ConnectDestination({ state }, { change -> change(state).also { state = it } }, { directory }, { now },
        object : RemotePlayer {
            override fun overlay() = overlay
            override fun nextEpisode(instance: String) = nextEpisode
            override fun navigate(session: String, input: TvInput) = calls.add(input.key.name)
            override fun sources(ticket: String) = listOf(RemoteSource("choice", "Source 1"))
            override fun selectSource(ticket: String, id: String) = id == "choice" && calls.add("source=" + ticket)
            override fun stop(instance: String) = calls.add("stop")
            override fun setPaused(instance: String, paused: Boolean) = calls.add("pause=$paused")
            override fun seek(instance: String, positionMs: Long) = calls.add("seek=$positionMs")
        }, other = object : OtherControls {
            override fun allowed(peer: String) = approved && peer == "phone"
            override fun status() = OtherApps(listOf(RemoteSource("example","Example")), external)
            override fun action(id: String, token: String?, position: Long?): Boolean {
                if (id.startsWith("app:")) return calls.add(id)
                if (token == null || token != external?.token) return false
                return calls.add("$id:$position")
            }
            override fun navigate(input: TvInput) = false
        })
    @Test fun temporaryVideoUsesItsOwnCommandsWithoutChangingTheQueue() {
        val phone = attach("phone")
        val old = cmd(phone, RemoteOperation.STOP)
        val original = state
        approved = true
        external = OtherMedia("old", "Background", "Other", RemotePlayback(true), false, false)
        receiver.command("phone", cmd(phone, RemoteOperation.SNAPSHOT).copy(entry = REMOTE_CONTROLS))
        receiver.command("phone", cmd(phone, RemoteOperation.SNAPSHOT).copy(entry = CROSS_APP))
        val temporary = object : RemoteOverlay {
            override val row = RemoteRow("random", "Stash", null, null)
            override var playback = RemotePlayback(true, 0, 100000, true, true)
            override fun stop(): Boolean { overlay = null; return calls.add("stop-temp") }
            override fun setPaused(paused: Boolean): Boolean {
                playback = playback.copy(playing = !paused)
                return calls.add("paused=$paused")
            }
            override fun seek(positionMs: Long): Boolean {
                playback = playback.copy(position = positionMs)
                return calls.add("seek-temp")
            }
        }
        overlay = temporary
        val current = receiver.observe(phone, "phone").snapshot!!
        assertEquals(temporary.row, current.current)
        assertNull(current.other?.media)
        assertFalse(current.showNext)
        assertEquals("stale", receiver.command("phone", old).result)
        fun command(op: RemoteOperation) = cmd(phone, op).copy(instance = current.instance)
        val pause = command(RemoteOperation.SET_PAUSED).copy(paused = true)
        assertFalse(receiver.command("phone", pause).snapshot!!.playback.playing)
        assertEquals("applied", receiver.command("phone", pause).result)
        val seek = command(RemoteOperation.SEEK).copy(positionMs = 23000)
        assertEquals(23000L, receiver.command("phone", seek).snapshot!!.playback.position)
        temporary.playback = temporary.playback.copy(canSeek = false)
        assertEquals("unavailable", receiver.command("phone", seek.copy(id = UUID.randomUUID().toString())).result)
        assertEquals("unavailable", receiver.command("phone", command(RemoteOperation.NEXT)).result)
        assertEquals("applied", receiver.command("phone", command(RemoteOperation.STOP)).result)
        assertEquals("stale", receiver.command("phone", command(RemoteOperation.STOP)).result)
        assertEquals(original.current!!.instance, receiver.observe(phone, "phone").snapshot!!.instance)
        assertSame(original, state)
        assertEquals(listOf("paused=true", "seek-temp", "stop-temp"), calls)
    }

    @Test fun crossAppControlRequiresIndependentGrantAndNegotiationAndHonoursRevocation() {
        val phone = attach("phone")
        val request = cmd(phone, RemoteOperation.NAVIGATE).copy(entry = "app:example")
        val before = state
        receiver.command("phone",cmd(phone,RemoteOperation.SNAPSHOT).copy(entry = REMOTE_CONTROLS))
        approved = true
        assertNull(receiver.observe(phone,"phone").snapshot!!.other)
        assertEquals("unavailable", receiver.command("phone",request).result)
        approved = false
        receiver.command("phone",cmd(phone,RemoteOperation.SNAPSHOT).copy(entry = CROSS_APP))
        assertEquals("unavailable", receiver.command("phone",request).result)
        approved = true
        assertEquals("Example", receiver.observe(phone,"phone").snapshot!!.other!!.favourites.single().label)
        repeat(2) { assertEquals("applied",receiver.command("phone",request).result) }
        approved = false
        assertEquals("unavailable", receiver.command("phone",request).result)
        assertNull(receiver.observe(phone,"phone").snapshot!!.other)
        assertEquals(listOf("app:example"), calls)
        assertSame(before,state)
    }
    @Test fun phoneTransportFramesAddressOnlyTheDisplayedExternalSession() {
        val phone = attach("phone")
        val original = state
        approved = true
        external = OtherMedia("token-a", "Player", "Fixture", RemotePlayback(true, 2_000, 120_000, true, true), true, false)
        fun exchange(command: RemoteCommand): RemoteReply {
            fun wire(text: String): String {
                val bytes = ByteArrayOutputStream()
                ConnectFrames.write(bytes, text)
                return ConnectFrames.read(ByteArrayInputStream(bytes.toByteArray()))
            }
            val decoded = ConnectFrames.json.decodeFromString<RemoteCommand>(wire(ConnectFrames.json.encodeToString(command)))
            val reply = receiver.command("phone", decoded)
            return ConnectFrames.json.decodeFromString<RemoteReply>(wire(ConnectFrames.json.encodeToString(reply)))
        }
        exchange(cmd(phone,RemoteOperation.SNAPSHOT).copy(entry = REMOTE_CONTROLS))
        val media = exchange(cmd(phone,RemoteOperation.SNAPSHOT).copy(entry = CROSS_APP)).snapshot!!.other!!.media!!
        assertEquals(external, media)
        fun control(action: String, position: Long? = null) = cmd(phone,RemoteOperation.NAVIGATE)
            .copy(entry = action, before = media.token, positionMs = position)
        val pause = control("pause")
        repeat(2) { assertEquals("applied", exchange(pause).result) }
        assertEquals("applied", exchange(control("seek",32_000)).result)
        assertEquals("applied", exchange(control("play")).result)
        external = media.copy(token = "token-b")
        assertEquals("unavailable", exchange(control("next")).result)
        assertEquals(listOf("pause:null","seek:32000","play:null"), calls)
        assertSame(original, state)
    }

    private fun attach(key: String) = requireNotNull(receiver.attach(key, CONNECT_MAJOR).session)
    private fun cmd(session: String, op: RemoteOperation) = RemoteCommand(session = session, epoch = receiver.epoch,
        id = UUID.randomUUID().toString(), operation = op, revision = state.queueRevision, stateRevision = state.revision, instance = state.current?.instance)

    @Test fun unregisteredPlayerCanOnlyHandOffAnActiveIdleQueue() {
        val waiting = PlaybackQueue().enqueue(movie, false)
        assertTrue(waiting.ownsBoundary(null, false))
        assertFalse(waiting.ownsBoundary("stale", false))
        assertFalse(waiting.stop().ownsBoundary(null, false))
        assertFalse(waiting.startQueue().ownsBoundary(null, false))
        assertFalse(state.enqueue(movie, false).ownsBoundary(null, false))
        assertFalse(state.recover().enqueue(movie, false).ownsBoundary(null, false))
    }

    @Test fun phoneQueuedSpecialWinsAtNaturalEndEvenWithSeriesAutoplayOff() {
        val episode = QueueMedia("series", "tt4152216", "tt4152216:4:25", "Carnival Eats", 4, 25)
        val special = QueueMedia("series", "tt1020913", "tt1020913:0:4", "Diners, Drive-Ins and Dives", 0, 4, "Test special")
        val phone = attach("phone")
        for (op in listOf(RemoteOperation.ENQUEUE, RemoteOperation.PLAY_NEXT)) {
            state = PlaybackQueue().playNow(QueueAction(episode), "tv").started("tv", episode)
            val reply = receiver.command("phone", cmd(phone, op).copy(action = QueueAction(special)))
            assertEquals("applied", reply.result)
            val row = requireNotNull(receiver.observe(phone, "phone").snapshot).items.single()
            assertEquals("S00E04 · Test special", row.detailLabel())
            assertEquals("S00E04", row.copy(details = null).detailLabel())
            assertEquals(special.videoId, state.queuedEpisodePrompt()?.videoId)
            assertNull(state.stop().queuedEpisodePrompt())
            assertNull(state.pending)
            assertTrue(state.ownsBoundary("tv", managedGenerator = false))
            assertFalse(state.ownsBoundary("old", managedGenerator = false))
            assertFalse(state.stopAtBoundary(dismissedSuggestion = true, exiting = false))
            assertTrue(state.stopAtBoundary(dismissedSuggestion = false, exiting = true))
            val reserved = state.advance("tv", allowGenerator = false)
            val launch = requireNotNull(reserved.pending)
            assertEquals(special, launch.action.media)
            assertEquals(row.id, launch.entryId)
            assertSame(reserved, reserved.advance("tv", allowGenerator = true))
            val playing = reserved.started(launch.token, special)
            assertEquals(special, playing.current?.media)
            assertTrue(playing.entries.isEmpty())
            assertTrue(playing.stopAtBoundary(dismissedSuggestion = true, exiting = false))
        }
    }

    @Test fun oldControllersKeepTheirWireShapeAndNavigationRequiresANegotiatedSession() {
        val phone = attach("phone")
        val tablet = attach("tablet")
        val button = cmd(phone, RemoteOperation.NAVIGATE).copy(input = TvInput(TvKey.SELECT, KeyPhase.DOWN, UUID.randomUUID().toString()))
        val before = state
        assertEquals("invalid", receiver.command("phone", button).result)
        val capabilities = receiver.command("phone", cmd(phone, RemoteOperation.SNAPSHOT).copy(entry = REMOTE_CONTROLS))
        assertEquals("ReSeq TV", capabilities.deviceName)
        assertEquals(false, capabilities.snapshot?.canAdvance)
        val legacy = ConnectFrames.json.encodeToString(RemoteReply.serializer(), receiver.observe(tablet, "tablet"))
        assertFalse(legacy.contains("canAdvance"))
        assertFalse(legacy.contains("deviceName"))
        assertFalse(ConnectFrames.json.encodeToString(RemoteCommand.serializer(), cmd(phone, RemoteOperation.HEARTBEAT)).contains("input"))
        assertEquals("denied", receiver.command("tablet", button).result)
        assertEquals("applied", receiver.command("phone", button).result)
        assertEquals("applied", receiver.command("phone", button).result)
        receiver.disconnect(phone)
        assertEquals("denied", receiver.command("phone", button).result)
        assertEquals(listOf("SELECT"), calls)
        assertSame(before, state)
    }

    @Test fun manualNextUsesThePlayersSelectedEpisodeWithoutAnExplicitQueue() {
        val first = QueueMedia("series", "tt1", "tt1:1:6", "Firefly", 1, 4)
        val ordered = com.nuvio.tv.domain.model.TvdbPlaybackContext(78874, "dvd", 297995, 1, 5, listOf(297995), "tt1:1:3")
        val later = first.copy(videoId = "tt1:1:3", episode = 5, tvdb = ordered.encode())
        state = PlaybackQueue().playNow(QueueAction(first), "episode").started("episode", first)
        val phone = attach("phone")
        receiver.command("phone", cmd(phone, RemoteOperation.SNAPSHOT).copy(entry = REMOTE_CONTROLS))
        assertFalse(receiver.observe(phone, "phone").snapshot!!.showNext)
        nextEpisode = later
        assertTrue(receiver.observe(phone, "phone").snapshot!!.showNext)
        val skip = cmd(phone, RemoteOperation.NEXT)
        assertEquals("pending", receiver.command("phone", skip).result)
        assertEquals(later, state.pending?.action?.media)
        val ticket = state.pending?.token
        receiver.command("phone", skip)
        assertEquals(ticket, state.pending?.token)
        assertFalse(receiver.observe(phone, "phone").snapshot!!.showNext)
    }

    @Test fun skipPreservesExplicitPrecedenceAndTheActiveShuffleOrMixGenerator() {
        for (mode in listOf(QueueMode.SHUFFLE, QueueMode.MIX)) {
            val episode = QueueMedia("series", "tt1", "tt1:1:1", "Show", 1, 1)
            val action = QueueAction(episode, mode)
            val base = PlaybackQueue().playNow(action, "gen").started("gen", episode)
            val unrelated = episode.copy(contentId = "tt2")
            assertTrue(base.canAdvanceFromPhone("gen", null))
            assertEquals(action, base.advanceFromPhone("gen", unrelated).pending?.action)
            val queued = base.enqueue(movie, false)
            assertEquals(movie, queued.advanceFromPhone("gen", unrelated).pending?.action)
            assertSame(queued, queued.advanceFromPhone("stale", unrelated))
        }
    }

    @Test fun savedDestinationRequiresTheSameEnrolledIdentityAndAnExistingPin() {
        val active = directory!!
        val tv = SavedTv(SavedTv.scopeOf(active), "phone", "Living Room", null, "192.168.1.7:6223")
        assertTrue(tv.approvedBy(active))
        for (other in listOf(active.copy(profile = "2"), active.copy(subject = "other"), active.copy(localKey = "replaced"),
            active.copy(issuer = "other"), active.copy(approvedKeys = emptySet()))) assertFalse(tv.approvedBy(other))
    }

    @Test fun discoveryUsesDistinctConfiguredNamesAndFitsDnsServiceLabels() {
        assertEquals("Living Room Onn Box", connectServiceName(" Living Room Onn Box "))
        assertEquals("Bedroom Onn Box", connectServiceName("Bedroom Onn Box"))
        assertEquals("ReSeq TV", connectServiceName("\n  "))
        val label = connectServiceName("📺".repeat(30))
        assertTrue(label.toByteArray().size <= 63)
        assertEquals("📺".repeat(15), label)
    }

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
