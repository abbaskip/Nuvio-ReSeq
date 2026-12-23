package com.nuvio.tv.launcher

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.playbackqueue.ConnectEnrollment
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.tracking.TrackingProviderRegistry
import com.nuvio.tv.core.tracking.TrackingScrobbleCoordinator
import com.nuvio.tv.data.local.TraktSettingsDataStore
import com.nuvio.tv.data.local.WatchProgressSource
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.repository.WatchProgressRepository
import io.mockk.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ExternalSourceTrackingTest {
    @Test fun tubiLaunchTracksProgressAndCompletionWithoutThirdPartyAccounts() = runBlocking {
        val pkg = "com.tubitv"
        val profile = MutableStateFlow(3)
        val prefs = mockk<SharedPreferences>(relaxed = true)
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        every { prefs.edit() } returns editor
        every { editor.putLong(any(), any()) } returns editor
        every { editor.commit() } returns true
        every { prefs.getBoolean("track.3.$pkg", false) } returns true
        val context = mockk<Context> { every { getSharedPreferences(any(), any()) } returns prefs }
        val auth = mockk<AuthManager> {
            every { authState } returns MutableStateFlow<AuthState>(AuthState.FullAccount("test", "user@example.org"))
        }
        val profiles = mockk<ProfileManager> { every { activeProfileId } returns profile }
        val enrollment = mockk<ConnectEnrollment> { every { unlockedProfile() } returns 3 }
        val settings = mockk<TraktSettingsDataStore> {
            every { resolvedWatchProgressSource(3) } returns flowOf(WatchProgressSource.NUVIO_SYNC)
        }
        val repo = mockk<WatchProgressRepository>(relaxed = true)
        val registry = TrackingProviderRegistry(emptyList())
        val tracking = ExternalTracking(context, profiles, auth, enrollment, mockk(relaxed = true),
            repo, registry, mockk(), mockk(), TrackingScrobbleCoordinator(registry), mockk(),
            mockk(relaxed = true), settings)
        val row = WatchProgress("tt0102685", "movie", "Point Break", null, null, null, "tt0102685",
            null, null, null, 0, 0, 1)
        fun sample(second: Long) = Sample(pkg, "100066409", row.name, false,
            second * 1000, 1_000_000, true, at = (second - 800) * 1000)
        val connected = TvSessions.connected.value
        try {
            TvSessions.connected.value = true
            tracking.launched(3, pkg, row)
            tracking.sample(sample(810).copy(ad = true))?.join()
            tracking.sample(sample(820).copy(label = "Other film"))?.join()
            coVerify(exactly = 0) { repo.saveProgress(any(), any<Int>(), any()) }
            for (second in 830L..850L step 10) tracking.sample(sample(second))?.join()
            coVerify { repo.saveProgress(match { it.videoId == row.videoId && it.position == 830_000L }, 3, true) }
            tracking.sample(sample(855).copy(ad = true))?.join()
            for (second in 860L..910L step 10) tracking.sample(sample(second))?.join()
            coVerify(exactly = 1) { repo.markAsCompleted(match { it.videoId == row.videoId }, 3, true) }
            profile.value = 4
            assertNull(tracking.sample(sample(910)))
            coVerify(exactly = 0) { repo.saveProgress(any(), 4, true) }
        } finally {
            TvSessions.connected.value = connected
        }
    }
}
