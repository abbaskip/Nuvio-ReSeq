package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.storage.StorageTestContext
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.livetv.model.EpgAssignment
import com.nuvio.tv.livetv.model.EpgProgram
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class GuideBatchTest {
    @Test fun currentBoundaryUsesMatchingStartsExclusiveStopsAndAgeLimit() {
        val context = StorageTestContext(InstrumentationRegistry.getInstrumentation().targetContext)
        try {
            EpgDatabase(context).use { db ->
                val window = 30 * 3_600_000L
                val now = window + 1000
                db.replaceAll("bounds", linkedMapOf(
                    "unrelated" to listOf(EpgProgram(now + 1, now + 10, "Cooking")),
                    "upcoming" to listOf(EpgProgram(now + 20, now + 50, "Football")),
                    "current" to listOf(EpgProgram(now - 30, now + 30, "Football")),
                    "long" to listOf(EpgProgram(now - window + 9, now + 90, "Football"))
                ), emptyMap())
                val words = listOf("Football")
                db.visitSportsPrograms(now - window, now + 1, now, words) { _, _ -> }
                assertEquals(now + 10, db.nextCurrentSportsBoundary(now, words))
                assertEquals(now + 20, db.nextCurrentSportsBoundary(now + 10, words))
                assertEquals(now + 30, db.nextCurrentSportsBoundary(now + 20, words))
                assertEquals(now + 50, db.nextCurrentSportsBoundary(now + 30, words))
                assertEquals(now + 300_001, db.nextCurrentSportsBoundary(now + 50, words))
                assertEquals(now + 1, db.nextCurrentSportsBoundary(now, listOf("Cooking")))
            }
        } finally { context.deleteDatabase("livetv_guide.db") }
    }

    @Test fun sharedAiringsKeepEveryChannelWhenSearchingForLiveTeams() {
        val terms = List(48) { "team ${it + 100}" }
        val airings = List(600) { i ->
            EpgProgram(10, 20, "Live TV $i", "The latest news, weather and sport. " +
                if (i % 5 == 0) "Team ${100 + i % terms.size} vs United" else "A different programme")
        }.flatMap { programme -> List(6) { programme } }
        val start = android.os.SystemClock.elapsedRealtime()
        val expected = airings.filter { p ->
            terms.any { p.title.contains(it, true) || p.description?.contains(it, true) == true }
        }
        val next = android.os.SystemClock.elapsedRealtime()
        val search = com.nuvio.tv.livetv.sports.FixtureTextSearch(terms)
        val actual = airings.filter(search::matches)
        val end = android.os.SystemClock.elapsedRealtime()
        assertEquals(720, expected.size)
        assertEquals(expected, actual)
        android.util.Log.i("GuideStorageTest", "Shared airings: reference ${next-start} ms, grouped ${end-next} ms")
    }

    @Test fun changingTheTimeIndexPreservesBoundariesAndEqualStartOrder() = runBlocking {
        val context = StorageTestContext(InstrumentationRegistry.getInstrumentation().targetContext)
        try {
            EpgDatabase(context).use { db ->
                val first = EpgProgram(10, 40, "Football")
                val second = EpgProgram(10, 30, "Football")
                db.replaceAll("test", linkedMapOf("long" to listOf(first), "short" to listOf(second),
                    "ended" to listOf(EpgProgram(0, 20, "Football")),
                    "later" to listOf(EpgProgram(21, 50, "Football"))), emptyMap())
                val sql = db.writableDatabase
                assertTrue(CurrentGuideSearch.coversStop(sql))
                suspend fun verify() {
                    assertEquals(listOf(1L, 2L), CurrentGuideSearch.ids(sql, 0, 21, 20, listOf("football")))
                    assertEquals(listOf("long" to first), db.searchTitles("Football", setOf("long", "short"), 20, 21, 1))
                }
                verify()
                sql.execSQL("DROP INDEX programs_start")
                sql.execSQL("CREATE INDEX programs_start ON programs(start)")
                sql.execSQL("CREATE TABLE staged(start INTEGER,stop INTEGER)")
                sql.execSQL("CREATE INDEX next_programs_start ON staged(start,stop)")
                assertFalse(CurrentGuideSearch.coversStop(sql))
                verify()
                sql.execSQL("DROP TABLE staged")
                sql.execSQL("DROP INDEX programs_start")
                sql.execSQL("CREATE INDEX next_programs_start ON programs(start,stop)")
                assertTrue(CurrentGuideSearch.coversStop(sql))
                verify()
            }
        } finally { context.deleteDatabase("livetv_guide.db") }
    }

    @Test fun currentGuideMatchesTheFullIndexAndKeepsChannelOrder() {
        val context = StorageTestContext(InstrumentationRegistry.getInstrumentation().targetContext)
        try {
            EpgDatabase(context).use { db ->
                val words = com.nuvio.tv.livetv.sports.SportsTaxonomy.nodes
                    .flatMap { it.aliases.map { alias -> alias.term } }.distinct()
                val now = 40 * 3_600_000L
                db.replaceAll("test", (0 until 900).associate { channel ->
                    "ch$channel" to List(80) { hour ->
                        val start = hour * 3_600_000L
                        val title = if ((channel + hour) % 4 == 0) words[(channel + hour * 97) % words.size]
                            else "The world of cooking"
                        EpgProgram(start, start + 3_600_000L, title,
                            "Episode $hour featuring team$channel in this season of series" + (channel * 80 + hour))
                    }
                }, emptyMap())
                fun lookup(until: Long) = buildList {
                    db.visitSportsPrograms(now - 30 * 3_600_000L, until, now, words) { channel, program ->
                        add(channel to program)
                    }
                }
                // No fixture starts in the extra millisecond. This forces a full-index reference read.
                val start = android.os.SystemClock.elapsedRealtime()
                val full = lookup(now + 2)
                val cold = android.os.SystemClock.elapsedRealtime()
                val current = lookup(now + 1)
                val end = android.os.SystemClock.elapsedRealtime()
                assertTrue(full.isNotEmpty())
                assertEquals(full,current)
                assertEquals(full,lookup(now + 1))
                val repeat = android.os.SystemClock.elapsedRealtime()
                val teams = (100..299).map { "team$it" }
                val sql = db.readableDatabase
                val expected = teams.map { anchor ->
                    sql.rawQuery("SELECT term FROM search_words WHERE term LIKE ?", arrayOf("%$anchor%")).use { c ->
                        buildList { while (c.moveToNext()) add(c.getString(0)) }
                    }
                }
                val expanded = android.os.SystemClock.elapsedRealtime()
                val packed = sql.rawQuery("SELECT term FROM search_words", null).use { c ->
                    requireNotNull(GuideWordList.pack { if (c.moveToNext()) c.getString(0) else null })
                }
                val actual = teams.map { anchor -> buildList<String> {
                    packed.visit(anchor) { add(it); true }
                } }
                val finish = android.os.SystemClock.elapsedRealtime()
                assertEquals(expected, actual)
                val channels = teams.chunked(10).flatMap { db.findByWords(now, now + 1, now, it) }.map { it.first }
                assertEquals((100..299).map { "ch$it" }.toSet(), channels.toSet())
                android.util.Log.i("GuideStorageTest", "72k rows, ${full.size} hits. Full ${cold-start} ms, " +
                    "current ${end-cold} ms, repeat ${repeat-end} ms. Teams ${expanded-repeat} / ${finish-expanded} ms")
            }
        } finally { context.deleteDatabase("livetv_guide.db") }
    }

    @Test fun upgradingAStoredVersionThreeGuideKeepsListingsUntilTheNextSuccessfulSave(): Unit = runBlocking {
        val context = StorageTestContext(InstrumentationRegistry.getInstrumentation().targetContext)
        val path = context.getDatabasePath("livetv_guide.db")
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(path, null).use { legacy ->
            legacy.execSQL("CREATE TABLE programs (ch TEXT,start INTEGER,stop INTEGER,title TEXT,descr TEXT,cat TEXT,ep TEXT,icon TEXT,year INTEGER,people TEXT)")
            legacy.execSQL("CREATE INDEX next_programs_ch_start ON programs(ch,start)")
            legacy.execSQL("CREATE TABLE auto (ch TEXT PRIMARY KEY,source TEXT,xmltv TEXT)")
            legacy.execSQL("CREATE TABLE meta (k TEXT PRIMARY KEY,v TEXT)")
            legacy.execSQL("INSERT INTO meta VALUES ('fingerprint','published')")
            legacy.execSQL("INSERT INTO programs(ch,start,stop,title) VALUES ('original',1,10,'Existing appointment')")
            legacy.version = 3
        }
        try {
            EpgDatabase(context).use { db ->
                assertEquals("published", db.fingerprint())
                assertEquals("Existing appointment", db.program("original", 1)?.title)
                val listings = mutableListOf<String>()
                db.visitCurrentPrograms(5, listOf("original")) { _, program -> listings += program.title }
                assertEquals(listOf("Existing appointment"), listings)
            }
        } finally { context.deleteDatabase("livetv_guide.db") }
    }
    @Test fun aFullDatabaseLeavesTheOldGuideReadableAndCanRetryAfterSpaceReturns(): Unit = runBlocking {
        val context = StorageTestContext(InstrumentationRegistry.getInstrumentation().targetContext)
        try {
            EpgDatabase(context).use { db ->
                db.replaceAll("old", mapOf("ch" to listOf(EpgProgram(0, 10, "Old listing"))), emptyMap())
                val writer = db.startStage("source")
                writer.add("id", List(1536) { EpgProgram(it.toLong(), it + 1L, "Listing", "x".repeat(1800)) }) { false }
                writer.finish("ready", listOf(Triple("id", listOf("Channel"), null)))
                val sql = db.writableDatabase
                fun pragma(statement: String): Long {
                    sql.beginTransaction()
                    try {
                        val result = sql.rawQuery("PRAGMA " + statement, null).use { it.moveToFirst(); it.getLong(0) }
                        sql.setTransactionSuccessful()
                        return result
                    } finally { sql.endTransaction() }
                }
                val limit = pragma("max_page_count")
                val assignments = mapOf("ch" to EpgAssignment("source", "id"))
                try {
                    pragma("max_page_count=" + (pragma("page_count") + 48))
                    try {
                        db.replaceAllFromStageBatched("full", assignments, assignments, null, 0, 2000) {}
                        fail("Expected a real SQLite storage limit failure")
                    } catch (_: android.database.sqlite.SQLiteFullException) { }
                    assertEquals("old", db.fingerprint())
                    assertEquals("Old listing", db.program("ch", 0)?.title)
                } finally { pragma("max_page_count=" + limit) }
                db.replaceAllFromStageBatched("recovered", assignments, assignments, null, 0, 2000) {}
                assertEquals(1536, db.channelRange("ch", 0, 2000).size)
                assertEquals("recovered", db.fingerprint())
            }
        } finally { context.deleteDatabase("livetv_guide.db") }
    }
    @Test fun playlistVariantsRetainEveryListingWithOneStoredCopyPerSchedule(): Unit = runBlocking {
        val context = StorageTestContext(InstrumentationRegistry.getInstrumentation().targetContext)
        try {
            EpgDatabase(context).use { db ->
                val assignments = linkedMapOf<String, EpgAssignment>()
                val writer = db.startStage("provider")
                repeat(40) { schedule ->
                    val id = "schedule-$schedule"
                    writer.add(id, List(48) { slot ->
                        EpgProgram(slot * 1000L, (slot + 1) * 1000L, "Show $schedule/$slot", "Programme details ".repeat(18))
                    }) { false }
                    repeat(12) { assignments["playlist$it|$schedule"] = EpgAssignment("provider", id) }
                }
                writer.finish("ready", emptyList())
                fun rows() = db.readableDatabase.rawQuery("SELECT COUNT(*) FROM programs", null).use { it.moveToFirst(); it.getInt(0) }
                val start = android.os.SystemClock.elapsedRealtime()
                db.replaceAllFromStage("legacy", assignments, emptyMap(), assignments, null, 0, 48000)
                val oldMs = android.os.SystemClock.elapsedRealtime() - start
                val oldCount = rows()
                val readOld = android.os.SystemClock.elapsedRealtime()
                assertEquals(480, db.range(0, 48000, light = true).size)
                val oldReadMs = android.os.SystemClock.elapsedRealtime() - readOld
                val next = android.os.SystemClock.elapsedRealtime()
                db.replaceAllFromStageBatched("shared", assignments, assignments, null, 0, 48000) {}
                val newMs = android.os.SystemClock.elapsedRealtime() - next
                val newCount = rows()
                val readNew = android.os.SystemClock.elapsedRealtime()
                val displayed = db.range(0, 48000, light = true)
                val newReadMs = android.os.SystemClock.elapsedRealtime() - readNew
                assertEquals(40 * 12 * 48, oldCount)
                assertEquals(40 * 48, newCount)
                assertEquals(assignments.keys, displayed.keys)
                assertTrue(displayed.values.all { it.size == 48 })
                assertTrue(displayed.getValue("playlist0|0") === displayed.getValue("playlist1|0"))
                val details = db.range(0, 48000)
                assertEquals("Programme details ".repeat(18), details.getValue("playlist1|0").first().description)
                android.util.Log.i("GuideStorageTest", "480 channels: $oldCount legacy rows / $oldMs ms, $newCount shared rows / $newMs ms; read $oldReadMs ms vs $newReadMs ms")
            }
        } finally { context.deleteDatabase("livetv_guide.db") }
    }
    @Test fun cancellationKeepsPublishedGuideAndRetryPublishesAllBatches(): Unit = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val context = StorageTestContext(base)
        context.deleteDatabase("livetv_guide.db")
        val db = EpgDatabase(context)
        try {
            db.replaceAll("old", mapOf("channel" to listOf(EpgProgram(1,10000,"Old"))), emptyMap())
            val writer = db.startStage("source")
            val listings = (0 until 600).map { EpgProgram(it*1000L,it*1000L+1000,"New $it") }
            for (batch in listings.chunked(64)) {
                writer.add("xml",batch) { false }
                writer.pauseBatch()
                withContext(Dispatchers.Default) { delay(1) }
                writer.resumeBatch()
            }
            writer.finishBatched("stamp",listOf(Triple("xml",listOf("Channel"),null))) { delay(1) }
            val shared = EpgAssignment("source", "xml")
            val choices = mapOf("channel" to shared, "variant" to shared)
            var steps = 0
            try {
                db.replaceAllFromStageBatched("new",choices,choices,null,0,700000) {
                    assertEquals("old",db.fingerprint())
                    if (++steps == 3) throw CancellationException("fixture cancellation")
                    delay(1)
                }
                fail("Expected cancellation")
            } catch (_: CancellationException) { }
            assertEquals("old",db.fingerprint())
            assertEquals("Old",db.range(0,700000)["channel"]!!.single().title)
            repeat(2) {
                db.replaceAllFromStageBatched("new$it",choices,choices,null,0,700000) { delay(1) }
                assertEquals(600,db.range(0,700000)["channel"]!!.size)
                assertEquals("new$it",db.fingerprint())
            }
            val physicalRows = db.readableDatabase.rawQuery("SELECT COUNT(*) FROM programs", null).use {
                it.moveToFirst()
                it.getInt(0)
            }
            assertEquals(600, physicalRows)
            assertEquals(db.channelRange("channel", 0, 700000), db.channelRange("variant", 0, 700000))
            val nowOn = mutableSetOf<String>()
            db.visitCurrentPrograms(750, choices.keys) { ch, show -> if (show.title == "New 0") nowOn += ch }
            assertEquals(choices.keys, nowOn)
            assertEquals(choices.keys, db.findByWords(0, 1000, 500, listOf("New")).map { it.first }.toSet())
            db.mergeChannelArchive("channel", listOf(EpgProgram(0, 1000, "Catch-up")))
            assertEquals("Catch-up", db.program("channel", 0)?.title)
            assertEquals("New 0", db.program("variant", 0)?.title)
            assertEquals("New 1", db.program("channel", 1000)?.title)
            db.deleteChannels(listOf("channel"))
            assertEquals(600, db.channelRange("variant", 0, 700000).size)
            // Turning the setting off and on must also work after either index-name generation.
            repeat(2) {
                db.replaceAllFromStageBatched("batched$it",choices,choices,null,0,700000) { delay(1) }
                db.replaceAllFromStage("legacy$it",choices,emptyMap(),choices,null,0,700000)
                db.replaceAllFromStageBatched("again$it",choices,choices,null,0,700000) { delay(1) }
                assertEquals(600,db.range(0,700000)["channel"]!!.size)
                assertEquals("again$it",db.fingerprint())
            }
        } finally { db.close(); context.deleteDatabase("livetv_guide.db") }
    }
}

