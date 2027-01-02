package com.nuvio.tv.core.playbackqueue

import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.data.local.ProfileLockStateDataStore
import com.nuvio.tv.domain.model.AuthState
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
@ConscryptMode(ConscryptMode.Mode.OFF)
class ConnectBackgroundProfileTest {
    @Test fun forgettingOneRoomPreservesOtherRoomsTheDeviceKeyAndOtherProfiles() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences("connect_destination", 0)
        val account = AuthState.FullAccount("account", "test@example.test")
        val owner = QueueScope("issuer", account.userId, 1)
        val queue = MutableStateFlow<ScopedQueue?>(ScopedQueue(owner, PlaybackQueue()))
        val repo = mockk<PlaybackQueueRepository> {
            every { state } returns queue
            every { owner() } returns owner
        }
        val auth = mockk<AuthManager> { every { authState } returns MutableStateFlow<AuthState>(account) }
        val locks = mockk<ProfileLockStateDataStore> { every { pinEnabled } returns MutableStateFlow(emptyMap()) }
        val enrollment = ConnectEnrollment(context, repo, auth, locks)
        enrollment.enter(1)
        withTimeout(5000) { enrollment.eligibility.first { it == owner } }
        val cert = mockk<java.security.cert.X509Certificate>()
        io.mockk.mockkObject(ConnectKeys)
        try {
            every { ConnectKeys.localCertificate(any()) } returns cert
            every { ConnectKeys.fingerprint(cert) } returns "f".repeat(64)
            val other = "e".repeat(64)
            val file = java.io.File(context.noBackupFilesDir, "connect-paired-v2.json")
            file.writeText(ConnectFrames.json.encodeToString(mapOf("other-profile" to setOf(other))))
            assertTrue(enrollment.refresh())
            val identity = requireNotNull(enrollment.current())
            val scope = SavedTv.scopeOf(identity)
            val rooms = listOf("Living Room", "Bedroom TV", "Outside", "Pool Room Onn Box").mapIndexed { i, name ->
                val pin = (i + 1).toString().repeat(64)
                assertTrue(enrollment.remember(identity, pin))
                SavedTv(scope, pin, name, name, "192.0.2.${i + 1}:12345")
            }
            val before = requireNotNull(enrollment.current())
            val json = ConnectFrames.json
            prefs.edit().clear().putString("paired.$scope", json.encodeToString(rooms)).commit()
            val controller = ConnectController(context, enrollment)
            withTimeout(5000) { controller.paired.first { it == rooms } }
            // A different TV is the last-used target. It must not be disconnected or erased.
            val last = json.encodeToString(rooms[1])
            prefs.edit().putString("tv", last).commit()
            controller.forgetTv(rooms.first())
            withTimeout(5000) {
                while (prefs.getString("paired.$scope", null) != json.encodeToString(rooms.drop(1))) kotlinx.coroutines.delay(10)
            }
            assertEquals(last, prefs.getString("tv", null))
            assertFalse(enrollment.remember(before, rooms.first().pin))
            assertTrue(enrollment.refresh())
            assertEquals(before.localKey, enrollment.current()?.localKey)
            assertEquals(rooms.drop(1).map { it.pin }.toSet(), enrollment.current()?.approvedKeys)
            assertEquals(rooms.drop(1), controller.paired.first())
            assertEquals(setOf(other), json.decodeFromString<Map<String, Set<String>>>(file.readText())["other-profile"])
            controller.forgetTv(rooms[1])
            withTimeout(5000) { while (prefs.contains("tv")) kotlinx.coroutines.delay(10) }
            assertEquals(rooms.drop(2), controller.paired.first())
            io.mockk.verify(exactly = 0) { ConnectKeys.forget() }
        } finally { io.mockk.unmockkObject(ConnectKeys) }
    }

    @Test fun returningToTheAppRetriesOnlyAReceiverWithoutAnAddress() = runBlocking {
        val starts = Channel<Unit>(Channel.UNLIMITED)
        val enrollment = mockk<ConnectEnrollment>(relaxed = true) {
            coEvery { collectReceiverOwners(any()) } coAnswers {
                starts.send(Unit)
                awaitCancellation()
            }
        }
        val receiver = ConnectReceiverOwner(RuntimeEnvironment.getApplication(), enrollment, mockk(), mockk())
        try {
            receiver.serviceActive(true)
            withTimeout(5000) { starts.receive() }
            receiver.foreground(true)
            withTimeout(5000) { starts.receive() }
            receiver.address.value = "192.168.1.10:43893"
            receiver.foreground(false)
            receiver.foreground(true)
            assertNull(kotlinx.coroutines.withTimeoutOrNull(250) { starts.receive() })
        } finally {
            receiver.foreground(false)
            receiver.serviceActive(false)
        }
    }

    @Test fun missingQueueRecoversWithoutAnotherLoginOrProfileChange() = runBlocking {
        val account = AuthState.FullAccount("account", "member@example.test")
        val session = MutableStateFlow<AuthState>(account)
        val owner = QueueScope("issuer", account.userId, 1, 7)
        val queues = MutableStateFlow<ScopedQueue?>(null)
        val pins = MutableStateFlow(mapOf(1 to true))
        var attempts = 0
        val repo = mockk<PlaybackQueueRepository> {
            every { state } returns queues
            every { owner() } returns owner
            coEvery { update(owner, any()) } coAnswers {
                attempts++
                if (attempts == 1) throw java.io.IOException("Queue unavailable")
                PlaybackQueue().also { queues.value = ScopedQueue(owner, it) }
            }
        }
        val auth = mockk<AuthManager> { every { authState } returns session }
        val locks = mockk<ProfileLockStateDataStore> { every { pinEnabled } returns pins }
        val enrollment = ConnectEnrollment(RuntimeEnvironment.getApplication(), repo, auth, locks)
        enrollment.enter(1)
        enrollment.recoverReceiverQueue()
        assertEquals(0, attempts)
        pins.value = emptyMap()
        withTimeout(5000) { enrollment.eligibility.first { it == owner } }
        assertTrue(enrollment.receiverWaitMessage().contains("queue"))
        val started = Channel<QueueScope>(Channel.UNLIMITED)
        val listener = launch {
            enrollment.collectReceiverOwners { active -> if (active != null) started.send(active) }
        }
        try {
            assertEquals(owner, withTimeout(10_000) { started.receive() })
            enrollment.recoverReceiverQueue()
            assertEquals(2, attempts)
        } finally {
            listener.cancelAndJoin()
        }
    }

    @Test fun startupLoginRestartsReceiverOnlyForTheReadyAccountAndUnlockedProfile() = runBlocking {
        val account = AuthState.FullAccount("account", "member@example.test")
        val session = MutableStateFlow<AuthState>(AuthState.SignedOut)
        val owner = QueueScope("issuer", account.userId, 1)
        val liveOwner = MutableStateFlow<QueueScope?>(null)
        val queues = MutableStateFlow<ScopedQueue?>(ScopedQueue(QueueScope("", "", 1), PlaybackQueue()))
        val pins = MutableStateFlow<Map<Int, Boolean>>(emptyMap())
        val repo = mockk<PlaybackQueueRepository> {
            every { state } returns queues
            every { owner() } answers { liveOwner.value }
        }
        val auth = mockk<AuthManager> { every { authState } returns session }
        val locks = mockk<ProfileLockStateDataStore> { every { pinEnabled } returns pins }
        val enrollment = ConnectEnrollment(RuntimeEnvironment.getApplication(), repo, auth, locks)
        enrollment.enter(1)
        val events = Channel<String>(Channel.UNLIMITED)
        val listener = launch {
            enrollment.collectReceiverOwners { active ->
                if (active == null) events.send("waiting") else {
                    events.send("start ${active.account}")
                    try { awaitCancellation() } finally { events.trySend("stop") }
                }
            }
        }
        suspend fun expect(event: String) = assertEquals(event, withTimeout(5000) { events.receive() })
        try {
            expect("waiting")
            session.value = account
            expect("waiting") // The guest queue is still visible.
            queues.value = ScopedQueue(owner, PlaybackQueue())
            // Start the retry loop even if the live profile lookup isn't ready yet.
            expect("start account")
            assertFalse(enrollment.available())
            liveOwner.value = owner
            assertTrue(enrollment.available())
            queues.value = ScopedQueue(owner, PlaybackQueue().copy(revision = 1))
            session.value = AuthState.SignedOut
            expect("stop")
            expect("waiting")
            session.value = account
            expect("start account") // Same profile and queue, no activity restart.
            pins.value = mapOf(1 to true)
            expect("stop")
            expect("waiting")
            enrollment.localUnlock(account.userId, 1)
            expect("start account")
            enrollment.leave(1)
            expect("stop")
            expect("waiting")
        } finally {
            listener.cancelAndJoin()
        }
    }

    @Test fun disconnectedPhoneKeepsPairedTvsUntilForgotten() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences("connect_destination", 0)
        val owner = QueueScope("issuer", "account", 2)
        val identity = ConnectIdentity(owner.issuer, owner.account, "2", "phone", setOf("bedroom", "living"))
        val scope = SavedTv.scopeOf(identity)
        val bedroom = SavedTv(scope, "bedroom", "Bedroom", "Bedroom", "192.168.1.8:42310")
        val living = SavedTv(scope, "living", "Living", "Living", "192.168.1.9:43312")
        val activeIdentity = MutableStateFlow<ConnectIdentity?>(identity)
        val activeOwner = MutableStateFlow<QueueScope?>(owner)
        val enrollment = mockk<ConnectEnrollment>(relaxed = true) {
            every { devices } returns activeIdentity
            every { eligibility } returns activeOwner
            every { available() } returns true
            every { current() } answers { activeIdentity.value }
            coEvery { refresh() } returns true
        }
        val json = ConnectFrames.json
        prefs.edit().clear().putString("paired." + scope,
            json.encodeToString(listOf(bedroom, living))).commit()
        val controller = ConnectController(context, enrollment)
        withTimeout(5000) { controller.paired.first { it == listOf(bedroom, living) } }
        controller.disconnect()
        assertTrue(prefs.contains("paired." + scope))
        assertNull(controller.attached.value)
        activeIdentity.value = identity.copy(approvedKeys = setOf("living"))
        assertEquals(listOf(living), controller.paired.first())
        activeIdentity.value = null
        assertTrue(controller.paired.first().isEmpty())
        controller.clearDestinations()
        assertTrue(prefs.all.isEmpty())
        activeIdentity.value = identity
        assertTrue(controller.paired.first().isEmpty())
    }

    @Test fun closingTheActivityRetainsOnlyTheConnectedUnlockedScope() = runBlocking {
        val owner = QueueScope("issuer", "account", 2)
        val queues = MutableStateFlow<ScopedQueue?>(ScopedQueue(owner, PlaybackQueue()))
        val pins = MutableStateFlow<Map<Int, Boolean>>(emptyMap())
        val repo = mockk<PlaybackQueueRepository> {
            every { state } returns queues
            every { owner() } answers { queues.value?.owner }
        }
        val auth = mockk<AuthManager> { every { authState } returns MutableStateFlow<AuthState>(AuthState.FullAccount("account", "member@example.test")) }
        val locks = mockk<ProfileLockStateDataStore> { every { pinEnabled } returns pins }
        val enrollment = ConnectEnrollment(RuntimeEnvironment.getApplication(), repo, auth, locks)
        enrollment.enter(2)
        withTimeout(5000) { enrollment.eligibility.first { it == owner } }
        assertTrue(enrollment.leave(2, keepConnection = true))
        assertTrue(enrollment.available())
        queues.value = ScopedQueue(owner.copy(generation = 1), PlaybackQueue())
        assertFalse(enrollment.available())
        assertTrue(enrollment.releaseBackground())
        queues.value = ScopedQueue(owner, PlaybackQueue())
        assertFalse(enrollment.available())
        pins.value = mapOf(2 to true)
        enrollment.enter(2)
        withTimeout(5000) { while (enrollment.available()) kotlinx.coroutines.delay(5) }
        enrollment.localUnlock("account", 2)
        assertTrue(enrollment.available())
        assertFalse(enrollment.leave(2, keepConnection = true))
        assertFalse(enrollment.available())
    }
}
