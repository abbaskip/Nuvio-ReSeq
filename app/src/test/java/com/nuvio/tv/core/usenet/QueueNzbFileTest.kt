package com.nuvio.tv.core.usenet

import org.junit.Assert.*
import org.junit.Test

class QueueNzbFileTest {
    private val file = NzbFile("Example.mkv", listOf("part-1@fixture", "part-2@fixture"), 2048)
    private fun proof(vararg files: NzbFile) = NzbDocument(files.toList(), null).queueFileFingerprint()

    @Test fun theSameReleaseWithDifferentArticlesCannotSatisfyThePin() {
        val expected = requireNotNull(proof(file))
        assertTrue(expected.matches(Regex("[0-9a-f]{64}")))
        assertEquals(expected, proof(file.copy()))
        assertNotEquals(expected, proof(file.copy(articles = file.articles.reversed())))
        assertNotEquals(expected, proof(file.copy(articles = listOf("another@fixture"))))
        assertNotEquals(expected, proof(file.copy(name = "Different.mkv")))
    }

    @Test fun ambiguousPacksAndArchiveMembersCannotReceiveASingleFilePin() {
        assertNull(proof(file, file.copy(name = "Second.mkv")))
        assertNull(proof(file.copy(name = "pack.part01.rar")))
        assertNull(proof(file.copy(articles = emptyList())))
    }
}
