package com.nuvio.tv.core.playbackqueue

import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.data.local.ProfileLockStateDataStore
import com.nuvio.tv.domain.model.AuthState
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
