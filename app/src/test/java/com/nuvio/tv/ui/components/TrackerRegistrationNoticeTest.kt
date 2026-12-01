package com.nuvio.tv.ui.components

import com.nuvio.tv.data.local.TraktAuthDataStore
import com.nuvio.tv.data.mdblist.MdbListAuthStore
import com.nuvio.tv.data.simkl.AndroidSimklAuthStorage
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackerRegistrationNoticeTest {
    @Test fun onlyTheProfileWithAnEarlierTrackerConnectionIsEligible() = runTest {
        val trakt = mockk<TraktAuthDataStore>()
        val simkl = mockk<AndroidSimklAuthStorage>()
        val mdbList = mockk<MdbListAuthStore>()
        coEvery { trakt.hadPreviousRegistration(any()) } answers { firstArg<Int>() == 1 }
        every { simkl.hadPreviousRegistration(any()) } answers { firstArg<Int>() == 2 }
        every { mdbList.hadPreviousRegistration(any()) } answers { firstArg<Int>() == 3 }
        val history = TrackerRegistrationHistory(trakt, simkl, mdbList)
        for (profile in 1..4) assertEquals(profile <= 3, history.wasConnected(profile))
    }

    @Test fun onlyTheTrackerMigrationReleasesShowTheNoticeOnce() {
        for (release in listOf("1.0.0-rc.6", "0.1.0-beta.3.4")) {
            assertTrue(needsTrackerRegistrationNotice(release, false))
            assertFalse(needsTrackerRegistrationNotice(release, true))
        }
        for (other in listOf("1.0.0-rc.5.1", "1.0.0-rc.6.1", "0.1.0-beta.3.5")) {
            assertFalse(needsTrackerRegistrationNotice(other, false))
        }
    }
}
