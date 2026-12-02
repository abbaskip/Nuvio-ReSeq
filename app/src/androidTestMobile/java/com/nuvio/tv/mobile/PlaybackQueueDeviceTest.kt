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
            }
        } finally { SQLiteDatabase.deleteDatabase(file) }
    }
}
