package com.nuvio.tv.core.playbackqueue

import android.database.sqlite.SQLiteDatabase
import kotlinx.serialization.json.Json
import java.io.Closeable
import java.io.File

internal class QueueStorage(private val file: File) : Closeable {
    private val db by lazy {
        SQLiteDatabase.openOrCreateDatabase(file, null).also {
            it.execSQL("CREATE TABLE IF NOT EXISTS queue_v1 (issuer TEXT NOT NULL, account TEXT NOT NULL, profile INTEGER NOT NULL, payload TEXT NOT NULL, PRIMARY KEY(issuer, account, profile))")
        }
    }
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun update(owner: QueueScope, cached: PlaybackQueue?, recover: Boolean,
        change: (PlaybackQueue) -> PlaybackQueue): PlaybackQueue {
        db.beginTransaction()
        return try {
            val persisted = cached ?: read(owner)
            val previous = if (!recover || persisted.revision == 0L) persisted else persisted.recover()
            val after = change(previous)
            if (after != persisted) db.execSQL("INSERT OR REPLACE INTO queue_v1 VALUES (?,?,?,?)",
                arrayOf<Any>(owner.issuer, owner.account, owner.profile, json.encodeToString(PlaybackQueue.serializer(), after)))
            db.setTransactionSuccessful()
            after
        } finally {
            db.endTransaction()
        }
    }

    fun remove(owner: QueueScope) {
        db.delete("queue_v1", "issuer=? AND account=? AND profile=?", arrayOf(owner.issuer, owner.account, owner.profile.toString()))
    }

    private fun read(owner: QueueScope): PlaybackQueue {
        // A full queue of alternate-order episode contexts can exceed Android's CursorWindow size.
        val value = buildString {
            var offset = 1
            while (true) {
                val chunk = db.rawQuery("SELECT substr(payload, ?, 32768) FROM queue_v1 WHERE issuer=? AND account=? AND profile=?",
                    arrayOf(offset.toString(), owner.issuer, owner.account, owner.profile.toString())).use { c ->
                    if (c.moveToFirst()) c.getString(0) else ""
                }
                if (chunk.isEmpty()) break
                append(chunk)
                offset += 32768
            }
        }
        return if (value.isEmpty()) PlaybackQueue() else json.decodeFromString<PlaybackQueue>(value)
    }

    override fun close() = db.close()
}
