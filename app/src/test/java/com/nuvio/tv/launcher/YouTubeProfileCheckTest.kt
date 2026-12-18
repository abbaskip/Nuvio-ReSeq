package com.nuvio.tv.launcher

import org.junit.Assert.*
import org.junit.Test

class YouTubeProfileCheckTest {
    private val pkg = "com.google.android.youtube.tv"
    private val link = "https://www.youtube.com/watch?v=abcdefghijk&launch=launcher&t=16"

    @Test fun opensProfileBeforeSendingTheExactRecommendationOnConfirmation() {
        val requests = mutableListOf<String>()
        val start = requireNotNull(YouTubeProfileCheck.forVideo(pkg, "Original video", link))
        assertFalse(start.profileOpened)
        val confirm = requireNotNull(start.advance(requests::add))
        assertEquals(listOf("https://www.youtube.com/feed/you"), requests)
        assertTrue(confirm.profileOpened)
        assertEquals("Original video", confirm.title)
        assertNull(confirm.advance(requests::add))
        assertEquals(listOf("https://www.youtube.com/feed/you", link), requests)
    }

    @Test fun failedLaunchKeepsTheSameStepForRetryOrCancel() {
        val start = requireNotNull(YouTubeProfileCheck.forVideo(pkg, "Video", link))
        assertSame(start, start.advance { false })
        val confirm = requireNotNull(start.advance { true })
        assertSame(confirm, confirm.advance { false })
    }

    @Test fun skipsOtherAppsAndNonVideoLinks() {
        assertNull(YouTubeProfileCheck.forVideo("other.app", "Video", link))
        for (bad in listOf("https://www.youtube.com/", "https://www.youtube.com/watch?v=",
            "https://youtube.com.invalid/watch?v=abc", "https://user@youtube.com/watch?v=abc",
            "https://www.youtube.com/watch?xv=abc", "intent://youtube.com/watch?v=abc", "invalid url")) {
            assertNull(bad, YouTubeProfileCheck.forVideo(pkg, "Video", bad))
        }
    }
}
