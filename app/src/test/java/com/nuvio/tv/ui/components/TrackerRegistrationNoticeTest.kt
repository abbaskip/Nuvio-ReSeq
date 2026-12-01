package com.nuvio.tv.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackerRegistrationNoticeTest {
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
