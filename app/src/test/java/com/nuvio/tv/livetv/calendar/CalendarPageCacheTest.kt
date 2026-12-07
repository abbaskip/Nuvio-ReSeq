package com.nuvio.tv.livetv.calendar

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.Locale

class CalendarPageCacheTest {
    @get:Rule val temp = TemporaryFolder()
    private val page = CalendarPage(region = "AU", zone = "Australia/Sydney", checkedAt = 10,
        items = listOf(CalendarItem("series/1", "series", "Example", 20_000, CalendarKind.EPISODE)))

    @Test fun upgradeDiscardsLegacyHistoryEpisodesButKeepsTheFilmCache() {
        val cache = CalendarPageCache(temp.newFolder())
        val movie = page.items.single().copy(key = "movie/1", kind = CalendarKind.CINEMA)
        cache.write(1, page.copy(version = 3, inputSignature = "legacy", items = page.items + movie))
        val restored = cache.read(1, page.region, page.zone)!!
        assertEquals(listOf(movie), restored.items)
        assertNull(restored.inputSignature)
    }

    private fun pageFor(profile: Int) = page.copy(generation = CalendarPageCache.generation(profile))

    @Test fun independentProfilesAndRegionsWithAtomicLastGoodReplacement() {
        val dir = File(temp.root, "calendar")
        val cache = CalendarPageCache(dir)
        assertNull(cache.read(1, page.region, page.zone))
        assertFalse(dir.exists())
        val first = pageFor(1)
        cache.write(1, first)
        cache.write(2, pageFor(2).copy(items = emptyList()))
        assertEquals(first, cache.read(1, page.region, page.zone))
        assertTrue(cache.read(2, page.region, page.zone)!!.items.isEmpty())
        assertNull(cache.read(1, "NZ", page.zone))
        assertNull(cache.read(1, page.region, "Pacific/Auckland"))
        val large = first.copy(items = listOf(first.items.first().copy(detail = "a".repeat(CalendarPageCache.MAX_BYTES.toInt()))))
        assertThrows(IOException::class.java) { cache.write(1, large) }
        assertEquals(first, cache.read(1, page.region, page.zone))
        assertFalse(File(dir, "profile-1-week-0.tmp").exists())
        File(dir, "profile-1-week-0.json").writeText("{")
        assertNull(cache.read(1, page.region, page.zone))
    }

    @Test fun legacyTitleBacklogIsIgnoredAndEachProfileKeepsOnlySixWeeklySnapshots() {
        val directory = File(temp.root, "calendar").apply { mkdirs() }
        File(directory, "profile-4.json").writeText("""{"version":1,"remaining":4000}""")
        val cache = CalendarPageCache(directory)
        assertNull(cache.read(4, page.region, page.zone, 100))
        cache.write(41, pageFor(41).copy(weekStart = 100))
        repeat(8) { index -> cache.write(4, pageFor(4).copy(weekStart = 100L + 7 * index)) }
        assertEquals(6, directory.listFiles()!!.count { it.name.startsWith("profile-4-week-") })
        assertEquals(149L, cache.read(4, page.region, page.zone, 149)!!.weekStart)
        CalendarPageCache.clear(temp.root, 4)
        assertNotNull(cache.read(41, page.region, page.zone, 100))
    }

    @Test fun scheduleIsBoundedAndWeekNavigationSurvivesAYearBoundary() {
        val today = LocalDate.of(2026, 12, 31)
        val window = CalendarWindow.around(today, Locale.UK)
        assertEquals(LocalDate.of(2026, 12, 21).toEpochDay(), window.first)
        val items = (0..1500).map { page.items.first().copy(key = "row/" + it, day = today.toEpochDay()) }
        val distant = items.first().copy(key = "distant", day = window.last + 1)
        val saved = CalendarPolicy.displayed(items + items + distant, window, today.toEpochDay())
        assertEquals(CalendarPolicy.MAX_ITEMS, saved.size)
        assertEquals(saved.size, saved.distinctBy { it.key }.size)
        assertFalse(distant in saved)
    }

    @Test fun displayOrderAndFirstDuplicateSurviveTheSelectionBoundary() {
        val window = CalendarWindow(10L, 13L)
        val rows = (0..CalendarPolicy.MAX_ITEMS).map { index ->
            CalendarItem("row/$index", "fixture", "Title ${index % 17}", 10L + index % 4, CalendarKind.SPORT,
                time = if (index % 3 == 0) null else index % 5L,
                followedTeam = if (index % 7 == 0) "team" else null)
        }.shuffled(kotlin.random.Random(17))
        val order = compareBy<CalendarItem> { it.day }.thenBy { it.time ?: Long.MAX_VALUE }
            .thenByDescending { it.followedTeam != null }.thenBy { it.title }.thenBy { it.key }
        for (size in listOf(0, 1, 360, CalendarPolicy.MAX_ITEMS, CalendarPolicy.MAX_ITEMS + 1)) {
            val first = rows.take(size)
            val duplicates = first.map { it.copy(title = "Later duplicate") }
            val input = first + duplicates + rows.first().copy(day = 20)
            val selected = first.sortedWith(compareBy<CalendarItem> { kotlin.math.abs(it.day - 12L) }
                .thenBy { it.day }.thenBy { it.time ?: Long.MAX_VALUE }.thenByDescending { it.followedTeam != null }
                .thenBy { it.key }).take(CalendarPolicy.MAX_ITEMS)
            assertEquals(selected.sortedWith(order), CalendarPolicy.displayed(input, window, 12L))
        }
    }

    @Test fun fullWeekProjectionKeepsTheSameRowsWithOneSort() {
        val start = 20_000L
        val window = CalendarWindow(start, start + 6)
        val input = List(900) { index ->
            CalendarItem("event/$index", "fixture", "Match ${index % 40}", start + index % 7,
                CalendarKind.SPORT, time = index % 12L, followedTeam = if (index % 11 == 0) "team" else null)
        }.shuffled(kotlin.random.Random(13))
        val today = start + 3
        fun previous() = input.asSequence().filter { it.day in window }.distinctBy { it.key }
            .sortedWith(compareBy<CalendarItem> { kotlin.math.abs(it.day - today) }.thenBy { it.day }
                .thenBy { it.time ?: Long.MAX_VALUE }.thenByDescending { it.followedTeam != null }.thenBy { it.key })
            .take(CalendarPolicy.MAX_ITEMS)
            .sortedWith(compareBy<CalendarItem> { it.day }.thenBy { it.time ?: Long.MAX_VALUE }
                .thenByDescending { it.followedTeam != null }.thenBy { it.title }.thenBy { it.key }).toList()
        fun current() = CalendarPolicy.displayed(input, window, today)
        assertEquals(previous(), current())
        fun measure(projection: () -> List<CalendarItem>): Double {
            var total = 0
            val begin = System.nanoTime()
            repeat(10) { total += projection().size }
            val elapsed = System.nanoTime() - begin
            assertEquals(input.size * 10, total)
            return elapsed / 1_000_000.0
        }
        repeat(3) { measure(::previous); measure(::current) }
        val before = mutableListOf<Double>()
        val after = mutableListOf<Double>()
        repeat(9) { round ->
            if (round % 2 == 0) before += measure(::previous)
            after += measure(::current)
            if (round % 2 != 0) before += measure(::previous)
        }
        println("Calendar, 10 projections of 900 entries: previous=${before.sorted()[4]} ms, current=${after.sorted()[4]} ms")
    }

    @Test fun deletingAProfileInvalidatesARefreshThatFinishesAfterTheSlotIsReused() {
        val id = 41
        val cache = CalendarPageCache(File(temp.root, "calendar"))
        val old = pageFor(id)
        cache.write(id, old)
        CalendarPageCache.clear(temp.root, id)
        assertNull(cache.read(id, old.region, old.zone))
        assertThrows(kotlinx.coroutines.CancellationException::class.java) { cache.write(id, old) }
        val replacement = old.copy(items = emptyList(), generation = CalendarPageCache.generation(id))
        cache.write(id, replacement)
        assertEquals(replacement, cache.read(id, old.region, old.zone))
    }
}
