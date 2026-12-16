package com.nuvio.tv.livetv.data

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import androidx.core.database.sqlite.transaction

/** Time-first equivalent of the broad guide search. Return null for a full-index retry.
 * No channel expansion or publication occurs until the complete ID set is available. */
internal object CurrentGuideSearch {
    private const val MAX_ROWS = 10_000
    private const val MAX_CHARS = 1_250_000

    fun ids(guide: SQLiteDatabase, from: Long, until: Long, minStop: Long, queries: List<String>): List<Long>? {
        // Intersect the two covering time indexes before fetching any programme text.
        // Shared schedules remain one physical document regardless of channel count.
        val sql = "SELECT rowid,title,descr FROM programs WHERE rowid IN (" +
            "SELECT rowid FROM programs WHERE start>=? AND start<? INTERSECT " +
            "SELECT rowid FROM programs WHERE stop>?) LIMIT ${MAX_ROWS + 1}"
        val args = arrayOf(from.toString(), until.toString(), minStop.toString())
        try {
            guide.rawQuery(sql, args).use { rows ->
                if (rows.count > MAX_ROWS) return null
                if (rows.count == 0) return emptyList()
                SQLiteDatabase.create(null).use { local ->
                    // Keep the same tokenizer, phrase grammar and physical row IDs as program_search.
                    local.execSQL("CREATE VIRTUAL TABLE live USING fts4(title,descr,content='',tokenize=unicode61)")
                    local.transaction {
                        compileStatement("INSERT INTO live(docid,title,descr) VALUES (?,?,?)").use { insert ->
                            var remaining = MAX_CHARS
                            while (rows.moveToNext()) {
                                val title = rows.getString(1).orEmpty()
                                val description = rows.getString(2).orEmpty()
                                remaining -= title.length + description.length
                                if (remaining < 0) return null
                                insert.bindLong(1, rows.getLong(0))
                                insert.bindString(2, title)
                                insert.bindString(3, description)
                                insert.executeInsert()
                            }
                        }
                    }
                    val hits = queries.joinToString(" UNION ") { "SELECT docid FROM live WHERE live MATCH ?" }
                    return local.rawQuery("$hits ORDER BY 1", queries.toTypedArray()).use { matches ->
                        buildList { while (matches.moveToNext()) add(matches.getLong(0)) }
                    }
                }
            }
        } catch (_: SQLiteException) {
            // Some TV SQLite builds lack contentless FTS. The persistent index still works.
            return null
        }
    }
}
