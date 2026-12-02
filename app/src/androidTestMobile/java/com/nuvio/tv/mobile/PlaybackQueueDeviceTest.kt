package com.nuvio.tv.mobile

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.core.playbackqueue.*
import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlaybackQueueDeviceTest {
    @Test fun fiftyEditsAtFiveHundredItemsSurviveReopen() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.noBackupFilesDir, "queue-capacity-" + UUID.randomUUID() + ".db")
        val owner = QueueScope("", "", 2)
        val entries = (0 until 500).map {
            ExplicitEntry(it.toString(), QueueAction(QueueMedia("movie", "tt" + it, "tt" + it, "Film " + it)))
        }
        try {
            val times = mutableListOf<Long>()
            val saved = QueueStorage(file).use { store ->
                var q = store.update(owner, null, false) { it.copy(entries = entries, revision = 1, queueRevision = 1) }
                repeat(50) {
                    val start = android.os.SystemClock.elapsedRealtimeNanos()
                    q = store.update(owner, q, false) { old -> old.move(old.entries.last().id, old.entries.first().id) }
                    times += (android.os.SystemClock.elapsedRealtimeNanos() - start) / 1_000_000
                }
                q
            }
            android.util.Log.i("QueuePerf", "SQLite 500 rows / 50 edits p95=" + times.sorted()[47] + " ms")
            assertEquals(51L, saved.queueRevision)
            QueueStorage(file).use { store -> assertEquals(saved.entries, store.update(owner, null, true) { it }.entries) }
        } finally { SQLiteDatabase.deleteDatabase(file) }
    }

    @Test fun reopeningDatabaseParksUnconfirmedPlaybackAndIsolatesProfiles() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.noBackupFilesDir, "queue-test-" + UUID.randomUUID() + ".db")
        val owner = QueueScope("", "", 1)
        val other = QueueScope("", "", 2)
        val action = QueueAction(QueueMedia("movie", "tt123", "tt123", "Queued film"))
        try {
            QueueStorage(file).use { db ->
                db.update(owner, null, true) { it.enqueue(action, false).startQueue("in-flight") }
                assertTrue(db.update(other, null, true) { it }.entries.isEmpty())
                runCatching { db.update(owner, null, false) { error("cancelled edit") } }
            }
            QueueStorage(file).use { db ->
                val restored = db.update(owner, null, true) { it }
                assertTrue(restored.parked)
                assertNull(restored.current)
                assertNull(restored.pending)
                assertEquals(action, restored.entries.single().action)
                assertEquals(restored, db.update(owner, null, false) { it.started("in-flight", action.media) })
                val committed = db.update(owner, null, false) { it.startQueue("new").started("new", action.media) }
                assertEquals("new", committed.current?.instance)
                assertTrue(committed.entries.isEmpty())
                db.update(other, null, false) { it.enqueue(action, false) }
                db.remove(owner)
                assertEquals(PlaybackQueue(), db.update(owner, null, true) { it })
                assertEquals(action, db.update(other, null, false) { it }.entries.single().action)
            }
        } finally { SQLiteDatabase.deleteDatabase(file) }
    }
}
