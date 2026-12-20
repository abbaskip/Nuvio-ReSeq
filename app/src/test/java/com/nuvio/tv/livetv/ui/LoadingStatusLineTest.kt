package com.nuvio.tv.livetv.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LoadingStatusLineTest {
    @Test fun waitingNoticeExpiresEvenWhenTheGuideIsStillMarkedBusy() {
        val line = loadingStatusLine("Waiting for memory", "Matching guide data…", null, false)
        assertEquals("Waiting for memory", line?.text)
        assertEquals(30_000L, line?.timeoutMs)
    }

    @Test fun retainedFailureGetsItsOwnTimeoutAfterProgressEnds() {
        val active = loadingStatusLine(null, "Downloading EPG", "Feed failed", false)
        assertEquals("Downloading EPG", active?.text)
        assertNull(active?.timeoutMs)
        val final = loadingStatusLine(null, null, "Feed failed", true)
        assertEquals(LoadingStatusLine("Feed failed", 30_000L, error = true), final)
    }

    @Test fun successStaysBriefAndIdleHasNoMessage() {
        assertEquals(3_000L, loadingStatusLine(null, null, null, true)?.timeoutMs)
        assertNull(loadingStatusLine(null, null, null, false))
    }
}
