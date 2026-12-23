package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.model.EpgProgram
import org.junit.Assert.*
import org.junit.Test

class GuideWindowResidencyTest {
    @Test fun `movie drops only expanded days and leaves history and the overlapping programme intact`() {
        val history = EpgProgram(1, 3, "Catch up")
        val current = EpgProgram(3, 7, "Now")
        val future = EpgProgram(7, 9, "Tomorrow")
        val rows = listOf(history, current, future)
        val original = mapOf("expanded" to rows, "other" to rows, "late" to listOf(future))
        val result = playbackGuideWindow(original, setOf("expanded", "late"), 7)
        assertEquals(listOf(history, current), result["expanded"])
        assertSame(rows, result["other"])
        assertFalse("late" in result)
        assertSame(original, playbackGuideWindow(original, emptySet(), 7))
        assertSame(original, playbackGuideWindow(original, setOf("expanded"), 10))
        assertEquals(3, original.getValue("expanded").size)
    }

    @Test fun `fifty thousand channels never warm more than six hundred programme windows`() {
        val owner=GuideWindowResidency()
        owner.warm((0 until 50_001).map { "channel$it" })
        assertEquals(600,owner.keys().size)
        val data=(0 until 50_001).associate { "channel$it" to listOf(EpgProgram(1,3,"Long programme title".repeat(10))) }
        assertEquals(owner.keys().toSet(),owner.retain(data).keys)
        assertEquals(600,owner.retain(data).values.sumOf { it.size })
    }
    @Test fun `visible rows outside the first group load and evict old windows without changing their schedules`() {
        val owner=GuideWindowResidency(3)
        owner.warm(listOf("one","two","three"))
        val saved=listOf(EpgProgram(1,3,"Programme"),EpgProgram(3,6,"Next"))
        val first=owner.retain(mapOf("one" to saved,"two" to saved,"three" to saved))
        owner.request(listOf("far-row"))
        val current=owner.retain(first+mapOf("far-row" to saved))
        assertFalse("one" in current)
        assertSame(saved,current["far-row"])
        // A late warm-up cannot evict the row now on screen or resurrect its old read.
        owner.warm(listOf("one"))
        assertFalse("one" in owner.retain(current+mapOf("one" to saved)))
        owner.request(listOf("one"))
        assertSame(saved,owner.retain(current+mapOf("one" to saved))["one"])
    }
    @Test fun `only the resident prefix is visited when it contains every requested channel`() {
        val owner = GuideWindowResidency()
        var visited = 0
        val playlist = (0 until 250_000).asSequence().map { visited++; "ch$it" }.asIterable()
        owner.restrict(playlist)
        assertEquals(0, visited)
        owner.request(playlist)
        assertEquals(600, visited)
        visited = 0
        owner.restrict(playlist)
        assertEquals(600, visited)
        assertEquals((0 until 600).map { "ch$it" }, owner.keys())
    }

    @Test fun `sparse surviving channels retain their original order after a playlist changes`() {
        val owner = GuideWindowResidency(3)
        owner.request(listOf("last", "removed", "first"))
        owner.restrict(listOf("first", "new", "last"))
        assertEquals(listOf("last", "first"), owner.keys())
    }

    @Test fun `removed playlists release their warm demand`() {
        val owner=GuideWindowResidency(2)
        owner.warm(listOf("old|one","old|two"))
        owner.restrict(setOf("new|one"));owner.warm(listOf("new|one"))
        assertEquals(listOf("new|one"),owner.keys())
    }
}
