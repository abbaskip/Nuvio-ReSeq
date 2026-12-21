package com.nuvio.tv.data.repository

import java.lang.ref.WeakReference
import okio.HashingSink
import okio.blackholeSink
import okio.buffer
import okio.utf8Size

/** The resolver receives immutable lists. Reuse their fingerprints without retaining large shows. */
internal class EpisodeCatalogFingerprints {
    private data class Entry(val rows: WeakReference<List<EpisodeMappingEntry>>, val fingerprint: String)
    private val recent = ArrayDeque<Entry>()

    fun of(rows: List<EpisodeMappingEntry>): String {
        synchronized(recent) { recent.firstOrNull { it.rows.get() === rows }?.let { return it.fingerprint } }
        val hash = HashingSink.sha256(blackholeSink())
        hash.buffer().use { output ->
            fun writeField(text: String?) {
                output.writeLong(text?.utf8Size() ?: -1L)
                if (text != null) output.writeUtf8(text)
            }
            for (row in rows) {
                output.writeInt(row.season).writeInt(row.episode)
                writeField(row.title)
                writeField(row.videoId)
            }
        }
        val fingerprint = hash.hash.hex()
        synchronized(recent) {
            if (recent.size >= 64) recent.removeFirst()
            recent.addLast(Entry(WeakReference(rows), fingerprint))
        }
        return fingerprint
    }
}
