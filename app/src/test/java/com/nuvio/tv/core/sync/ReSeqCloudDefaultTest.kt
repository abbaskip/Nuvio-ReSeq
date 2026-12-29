package com.nuvio.tv.core.sync

import android.app.Application
import android.content.Context
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.domain.model.ServerCapabilities
import com.nuvio.tv.domain.model.ServerConfiguration
import io.mockk.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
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
@Config(manifest = Config.NONE, sdk = [28], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class ReSeqCloudDefaultTest {
    @Test fun loginStartsSyncAndExplicitOffSurvivesSignOut() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val session = MutableStateFlow<AuthState>(AuthState.SignedOut)
        val auth = mockk<AuthManager>()
        every { auth.authState } returns session
        every { auth.currentUserId } answers { (session.value as? AuthState.FullAccount)?.userId }
        coEvery { auth.getEffectiveUserId(false) } returns "first"
        val manager = mockk<ProfileManager>()
        every { manager.activeProfileId } returns MutableStateFlow(1)
        every { manager.isPrimaryProfileActive } returns true
        val setup = mockk<ReSeqCloudSetup>()
        every { setup.changes() } returns emptyFlow()
        val profileSync = mockk<ProfileSyncService>()
        val started = CompletableDeferred<Unit>()
        coEvery { profileSync.pullFromRemote(false) } coAnswers {
            started.complete(Unit)
            Result.failure(IllegalStateException("Offline fixture"))
        }
        val server = ServerConfiguration("https://example.test", "fixture", ServerCapabilities(true, true), false)
        val cloud = ReSeqCloudSync(context, auth, server, manager, profileSync, mockk(), mockk(), { setup })
        try {
            withTimeout(15000) {
                cloud.setForeground(true)
                val first = AuthState.FullAccount("first", "first@example.test")
                session.value = first
                cloud.state.first { it.enabled }
                started.await()
                cloud.state.first { it.message.startsWith("Sync paused") }
                coVerify(exactly = 0) { setup.capture(any()) }
                cloud.disable()
                cloud.state.first { it.available && !it.enabled }
                session.value = AuthState.SignedOut
                cloud.state.first { !it.available }
                session.value = first
                cloud.state.first { it.available && !it.enabled }
                cloud.setForeground(false)
                session.value = AuthState.FullAccount("second", "second@example.test")
                cloud.state.first { it.enabled }
                assertTrue(cloud.state.value.enabled)
            }
        } finally {
            val scope = cloud.javaClass.getDeclaredField("scope").apply { isAccessible = true }
            (scope.get(cloud) as CoroutineScope).cancel()
        }
    }

    @Test fun previouslySignedInDeviceDefaultsOnAndProtectsPreviousAccountsPlaylists() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("choice-test", Context.MODE_PRIVATE)
        val policy = CloudDevicePolicy(prefs)
        assertTrue(policy.enabled("first"))
        policy.rememberAccount("first")
        policy.setEnabled("first", false)
        assertFalse(CloudDevicePolicy(prefs).enabled("first"))
        assertTrue(policy.enabled("second"))
        policy.setEnabled("first", true)
        assertTrue(CloudDevicePolicy(prefs).enabled("first"))
        val local = mapOf("playlists" to "example")
        policy.rememberAccount("second")
        assertThrows(CloudConflict::class.java) {
            policy.checkAccount("second", local, emptyMap(), CloudChoice.MERGE)
        }
        policy.checkAccount("second", emptyMap(), local, CloudChoice.MERGE)
        policy.synced("second")
        policy.checkAccount("second", local, emptyMap(), CloudChoice.MERGE)
    }
}
