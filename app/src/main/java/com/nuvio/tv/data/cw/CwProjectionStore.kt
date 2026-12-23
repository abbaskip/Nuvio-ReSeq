package com.nuvio.tv.data.cw

import com.google.gson.GsonBuilder
import com.google.gson.TypeAdapter
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
import com.google.gson.reflect.TypeToken
import com.nuvio.tv.data.local.CachedInProgressItem
import com.nuvio.tv.data.local.CachedNextUpItem
import java.io.File
import java.io.FileOutputStream
import android.system.Os
import java.lang.ref.WeakReference
import java.util.UUID

private typealias CompletionHistory = Map<String, Map<String, CwCompletion>>

// Each history record has two ID sets. The common empty and single-ID cases
// need no hash tables, while split/combined episodes retain all distinct IDs.
private object EpisodeIds : TypeAdapter<Set<Long>>() {
    override fun read(input: JsonReader): Set<Long> {
        input.beginArray()
        val ids = if (!input.hasNext()) emptySet() else {
            val first = input.nextLong()
            if (!input.hasNext()) setOf(first) else linkedSetOf(first).apply {
                while (input.hasNext()) add(input.nextLong())
            }
        }
        input.endArray()
        return ids
    }

    override fun write(output: JsonWriter, ids: Set<Long>) {
        output.beginArray()
        ids.forEach { output.value(it) }
        output.endArray()
    }
}

/** The repository mutex serializes commits. Only the projection rename publishes a revision.
 * A new immutable history file is durable before a projection can refer to it. */
internal class CwProjectionStore(private val directory: File) {
    private val gson = GsonBuilder()
        // The persisted field is Set<Long>. Kotlin's anonymous TypeToken would use ? extends Long.
        .registerTypeAdapter(
            TypeToken.getParameterized(Set::class.java, Long::class.javaObjectType).type,
            EpisodeIds.nullSafe()
        )
        .create()
    private val historyType = object : TypeToken<CompletionHistory>() {}.type
    private class Saved(val target: File, val id: String, history: CompletionHistory) {
        val records = WeakReference(history)
    }
    private var saved: Saved? = null

    private fun historyFile(target: File, id: String) =
        File(directory, "${target.nameWithoutExtension}.history-${UUID.fromString(id)}.json")
    private fun file(profile: Int, source: String) = File(directory, "projection_${profile}_${source}.json")

    fun read(profile: Int, source: String): CwProjection {
        val target = file(profile, source)
        if (target.exists()) {
            // Read directly into the model. A JSON tree can dwarf the actual episode records.
            val decoded = target.bufferedReader().use { gson.fromJson(it, CwProjection::class.java) }
            require(decoded.schema == 1 && decoded.profileId == profile && decoded.source == source) { "Invalid CW projection" }
            val id = decoded.completionFileId
            // Older documents had either inline completions or no completed field at all.
            val inline: CompletionHistory? = decoded.completed
            val history = if (id == null) inline.orEmpty() else historyFile(target, id).bufferedReader().use {
                requireNotNull(gson.fromJson<CompletionHistory>(it, historyType))
            }
            saved = id?.let { Saved(target, it, history) }
            return decoded.copy(completed = history)
        }
        // Claim the legacy snapshot only once, for the first selected source. Keep the old
        // files intact: migration must not clear a user's history or enrichment cache.
        val claimed = File(directory, "legacy_${profile}.migrated")
        if (claimed.exists() || directory.listFiles()?.any {
            it.name.startsWith("projection_${profile}_") && it.extension == "json" && ".history-" !in it.name
        } == true)
            return CwProjection(profileId = profile, source = source)
        fun <T> legacy(name: String, type: java.lang.reflect.Type): List<T> {
            val old = File(directory, "${name}_${profile}.json")
            return if (old.exists()) old.bufferedReader().use { gson.fromJson<List<T>>(it, type) } ?: emptyList() else emptyList()
        }
        val progress = legacy<CachedInProgressItem>("inprogress", object : TypeToken<List<CachedInProgressItem>>() {}.type)
        val next = legacy<CachedNextUpItem>("nextup", object : TypeToken<List<CachedNextUpItem>>() {}.type)
        val members = next.associate { it.contentId to CwMember(nextUp = it) }.toMutableMap()
        progress.forEach { members[it.contentId] = CwMember(inProgress = it) }
        val migrated = CwProjection(profileId = profile, source = source, members = members)
        write(migrated)
        claimed.writeText(source)
        return migrated
    }

    fun write(state: CwProjection) {
        directory.mkdirs()
        val target = file(state.profileId, state.source)
        // Reducers share immutable history on card-only revisions. A weak reference keeps
        // this optimization from retaining another profile's history across a switch.
        val prior = saved?.takeIf { it.target == target && it.records.get() === state.completed &&
            historyFile(target, it.id).isFile }
        val id = when {
            state.completed.isEmpty() -> null
            prior != null -> prior.id
            else -> UUID.randomUUID().toString()
        }
        if (id != null && prior == null) {
            atomicWrite(historyFile(target, id)) { gson.toJson(state.completed, historyType, it) }
        }
        val document = state.copy(completed = emptyMap()).apply { completionFileId = id }
        atomicWrite(target) { gson.toJson(document, it) }
        saved = id?.let { Saved(target, it, state.completed) }
        if (prior == null) {
            // Also reclaim orphan files left by an interrupted commit. Never touch another source.
            val prefix = target.nameWithoutExtension + ".history-"
            val keep = id?.let { historyFile(target, it).name }
            directory.listFiles()?.forEach { file ->
                if (file.name.startsWith(prefix) && file.name != keep) file.delete()
            }
        }
    }

    private inline fun atomicWrite(target: File, encode: (java.io.Writer) -> Unit) {
        val pending = File(directory, target.name + ".pending")
        FileOutputStream(pending).use { stream ->
            val writer = stream.bufferedWriter(Charsets.UTF_8)
            encode(writer)
            writer.flush()
            stream.fd.sync()
        }
        // rename(2) atomically replaces a same-directory file on every supported
        // Android API. On failure it throws and leaves the previous revision intact.
        Os.rename(pending.path, target.path)
    }
}
