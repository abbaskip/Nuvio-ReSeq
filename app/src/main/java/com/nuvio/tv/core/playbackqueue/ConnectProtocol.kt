@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
package com.nuvio.tv.core.playbackqueue

import kotlinx.serialization.Serializable
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.json.Json
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.UUID

/** Locally authenticated application scope and device pins for that scope. */
internal data class ConnectIdentity(
    val issuer: String, val subject: String, val profile: String, val localKey: String,
    val approvedKeys: Set<String>, val generation: Long = 0, val email: String = "",
) {
    fun sameScope(other: ConnectIdentity?) = other != null && issuer == other.issuer &&
        email == other.email && subject == other.subject && profile == other.profile && localKey == other.localKey && generation == other.generation
    fun permits(peerKey: String) = peerKey != localKey && peerKey in approvedKeys
}

internal object ConnectFrames {
    const val MAX_BYTES = 65_536
    val json = Json { encodeDefaults = true }
    fun read(input: InputStream): String {
        val data = DataInputStream(input)
        val n = data.readInt()
        require(n in 1..MAX_BYTES)
        val bytes = ByteArray(n)
        data.readFully(bytes)
        return Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    }
    fun write(output: OutputStream, frame: String) {
        val bytes = frame.toByteArray(Charsets.UTF_8)
        require(bytes.size in 1..MAX_BYTES)
        output.write(ByteBuffer.allocate(Int.SIZE_BYTES + bytes.size).putInt(bytes.size).put(bytes).array())
        output.flush()
    }
}

@Serializable
internal enum class RemoteOperation { SNAPSHOT, HEARTBEAT, ENQUEUE, PLAY_NEXT, REMOVE, MOVE, CLEAR, START, PLAY_NOW, STOP, NEXT, SET_PAUSED, SEEK, TUNE, CHOOSE_SOURCE, RETRY, UNPIN, RESUME_PREVIOUS, NAVIGATE }

internal const val CROSS_APP = "cross-app-v1"
@Serializable internal data class OtherApps(val favourites: List<RemoteSource>, val media: OtherMedia? = null)
@Serializable internal data class OtherMedia(val token: String, val app: String, val title: String,
    val playback: RemotePlayback, val next: Boolean, val previous: Boolean, val art: String? = null)

internal interface OtherControls {
    fun canConnect(peer: String): Boolean = true
    fun allowed(peer: String): Boolean
    fun status(): OtherApps
    fun action(id: String, token: String?, position: Long?): Boolean
    fun navigate(input: TvInput): Boolean
}

internal const val REMOTE_CONTROLS = "remote-controls-v1"
internal fun connectServiceName(name: String): String {
    // A DNS-SD service instance is a single label of at most 63 UTF-8 bytes.
    val clean = name.filterNot(Char::isISOControl).trim().ifBlank { "ReSeq TV" }
    var end = clean.length
    while (clean.substring(0, end).toByteArray(Charsets.UTF_8).size > 63) end = clean.offsetByCodePoints(end, -1)
    return clean.substring(0, end)
}
@Serializable internal enum class TvKey { UP, DOWN, LEFT, RIGHT, SELECT, BACK, HOME }
@Serializable internal enum class KeyPhase { DOWN, REPEAT, UP, CANCEL }
@Serializable internal data class TvInput(val key: TvKey, val phase: KeyPhase, val gesture: String)

@Serializable
internal data class RemoteCommand(
    val major: Int = CONNECT_MAJOR, val session: String, val epoch: String, val id: String,
    val operation: RemoteOperation, val revision: Long? = null, val instance: String? = null, val stateRevision: Long? = null,
    val action: QueueAction? = null, val entry: String? = null, val before: String? = null,
    val paused: Boolean? = null, val positionMs: Long? = null, val offset: Int = 0,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val input: TvInput? = null,
)

@Serializable
internal data class RemoteRow(val id: String, val title: String, val season: Int?, val episode: Int?, val details: String? = null, val channel: String? = null)

internal fun RemoteRow.detailLabel(): String {
    val number = season?.let { "S" + it.toString().padStart(2, '0') }.orEmpty() +
        episode?.let { "E" + it.toString().padStart(2, '0') }.orEmpty()
    return listOfNotNull(number.takeIf { it.isNotEmpty() }, details?.takeIf { it.isNotBlank() }).joinToString(" · ")
}

@Serializable
internal data class RemoteSource(val id: String, val label: String)

@Serializable
internal data class RemoteSnapshot(
    val epoch: String, val revision: Long, val queueRevision: Long, val instance: String?,
    val current: RemoteRow?, val context: String?, val contextGeneration: String?, val parked: Boolean,
    val total: Int, val offset: Int, val items: List<RemoteRow>,
    val playback: RemotePlayback = RemotePlayback(), val sources: List<RemoteSource> = emptyList(),
    val pending: Boolean = false, val failed: Boolean = false, val failedEntry: String? = null, val resumeTitle: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val canAdvance: Boolean? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val other: OtherApps? = null,
)

internal val RemoteSnapshot.showNext get() = !playback.live && !pending && instance != null &&
    (canAdvance ?: ((!parked && total > 0) || context != null))

@Serializable
internal data class RemoteReply(val result: String, val session: String? = null, val snapshot: RemoteSnapshot? = null, val revision: Long? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val deviceName: String? = null)

@Serializable
internal data class RemotePlayback(val playing: Boolean = false, val position: Long = 0, val duration: Long = 0,
    val canPause: Boolean = false, val canSeek: Boolean = false, val live: Boolean = false)

/** Ephemeral on-screen playback, independent of the saved queue and its continuation. */
internal interface RemoteOverlay {
    val row: RemoteRow
    val playback: RemotePlayback
    fun stop(): Boolean
    fun setPaused(paused: Boolean): Boolean
    fun seek(positionMs: Long): Boolean
}

internal interface RemotePlayer {
    fun overlay(): RemoteOverlay? = null
    fun nextEpisode(instance: String): QueueMedia? = null
    fun navigate(session: String, input: TvInput): Boolean = false
    fun releaseKeys(session: String) = Unit
    fun sample(instance: String?): RemotePlayback = RemotePlayback()
    fun sources(ticket: String): List<RemoteSource> = emptyList()
    fun selectSource(ticket: String, id: String): Boolean = false
    fun tune(channel: String): Boolean = false
    fun liveInstance(): String? = null
    fun liveRow(): RemoteRow? = null
    fun liveTitle(): String? = null
    fun stop(instance: String): Boolean
    fun setPaused(instance: String, paused: Boolean): Boolean
    fun seek(instance: String, positionMs: Long): Boolean
}

/** One instance per destination/profile. A state change and a receipt are serialized by the handler.
 * Receiver code supplies the TLS-authenticated fingerprint as peer, never a request field. */
internal class ConnectDestination(
    private val read: () -> PlaybackQueue,
    private val update: ((PlaybackQueue) -> PlaybackQueue) -> PlaybackQueue,
    private val directory: () -> ConnectIdentity?,
    private val now: () -> Long,
    private val player: RemotePlayer,
    private val deviceName: String = "ReSeq TV",
    private val other: OtherControls? = null,
) {
    val epoch = UUID.randomUUID().toString()
    private data class Session(val key: String, val issuer: String, val subject: String, val profile: String,
        val localKey: String, val generation: Long, val created: Long, var window: Long, var count: Int = 0, var controls: Boolean = false, var extended: Boolean = false,
        val inputs: LinkedHashMap<String, Receipt> = linkedMapOf())
    private data class Receipt(val command: RemoteCommand, val reply: RemoteReply)
    private val sessions = mutableMapOf<String, Session>()
    private val receipts = mutableMapOf<Pair<String, String>, Receipt>()

    @Synchronized fun attach(peer: String, major: Int): RemoteReply {
        val proof = directory() ?: return RemoteReply("denied")
        if (major != CONNECT_MAJOR || !proof.permits(peer) || other?.canConnect(peer) == false) return RemoteReply("denied")
        sessions.keys.toList().filterNot { valid(it, sessions[it]?.key.orEmpty()) }.forEach(::disconnect)
        if (sessions.size >= 4) return RemoteReply("busy")
        val id = UUID.randomUUID().toString()
        sessions[id] = Session(peer, proof.issuer, proof.subject, proof.profile, proof.localKey, proof.generation, now(), now())
        return RemoteReply("attached", id, snapshot(read(), 0))
    }

    @Synchronized fun observe(session: String, peer: String): RemoteReply =
        if (valid(session, peer)) RemoteReply("changed", snapshot = status(read(), 0, sessions.getValue(session))) else RemoteReply("denied")

    @Synchronized fun disconnect(session: String) {
        sessions.remove(session)
        player.releaseKeys(session)
        receipts.keys.removeAll { it.first == session }
    }

    private fun valid(id: String, peer: String): Boolean {
        val s = sessions[id] ?: return false
        val proof = directory() ?: return false
        return s.key == peer && proof.permits(peer) && other?.canConnect(peer) != false && s.issuer == proof.issuer &&
            s.subject == proof.subject && s.profile == proof.profile && s.localKey == proof.localKey && s.generation == proof.generation &&
            now() - s.created in 0 until 86_400_000L
    }

    private fun status(q: PlaybackQueue, offset: Int, session: Session): RemoteSnapshot {
        val base = snapshot(q, offset, session.controls)
        if (!session.extended || other?.allowed(session.key) != true) return base
        val apps = other.status()
        // Mobile gives third-party media precedence when present. Keep its app shortcuts
        // but never route the foreground player's buttons to an older external session.
        return base.copy(other = if (player.overlay() != null) apps.copy(media = null) else apps)
    }

    @Synchronized fun command(peer: String, c: RemoteCommand): RemoteReply {
        if (c.major != CONNECT_MAJOR || c.epoch != epoch || !valid(c.session, peer)) return RemoteReply("denied")
        if (runCatching { UUID.fromString(c.id).toString() }.getOrNull() != c.id) return RemoteReply("invalid")
        val s = sessions.getValue(c.session)
        if (now() - s.window >= 1000L) { s.window = now(); s.count = 0 }
        if (++s.count > 20) return RemoteReply("rate_limited")
        val q = read()
        if (c.operation == RemoteOperation.HEARTBEAT) return RemoteReply("alive", snapshot = status(q, 0, s))
        if (c.operation == RemoteOperation.SNAPSHOT) {
            if (c.offset !in 0..q.entries.size || c.offset > 0 && c.revision != q.queueRevision) return RemoteReply("stale")
            val negotiate = c.entry == REMOTE_CONTROLS && c.offset == 0
            if (negotiate) s.controls = true
            if (s.controls && c.entry == CROSS_APP) s.extended = true
            return RemoteReply("ok", snapshot = status(q, c.offset, s), deviceName = deviceName.takeIf { negotiate })
        }
        if (c.operation == RemoteOperation.NAVIGATE) {
            if (c.entry != null) {
                if (!s.extended || other?.allowed(peer) != true) return RemoteReply("unavailable")
                s.inputs[c.id]?.let { return if (it.command == c) it.reply else RemoteReply("collision") }
                val reply = RemoteReply(if (other.action(c.entry, c.before, c.positionMs)) "applied" else "unavailable")
                if (s.inputs.size >= 32) s.inputs.remove(s.inputs.keys.first())
                s.inputs[c.id] = Receipt(c, reply)
                return reply
            }
            val input = c.input ?: return RemoteReply("invalid")
            if (!s.controls || runCatching { UUID.fromString(input.gesture).toString() }.getOrNull() != input.gesture) return RemoteReply("invalid")
            s.inputs[c.id]?.let { return if (it.command == c) it.reply else RemoteReply("collision") }
            val reply = RemoteReply(if (player.navigate(c.session, input) || (s.extended && other?.allowed(peer) == true && other.navigate(input))) "applied" else "unavailable")
            if (s.inputs.size >= 32) s.inputs.remove(s.inputs.keys.first())
            s.inputs[c.id] = Receipt(c, reply)
            return reply
        }
        val key = c.session to c.id
        receipts[key]?.let { return if (it.command == c) it.reply else RemoteReply("collision") }
        if (receipts.size >= 4096) return RemoteReply("reconnect")
        // Transport commands for a temporary player must never run a queue transaction.
        // In particular, stopping it must not clear a pending source or mark a film stopped.
        val overlay = player.overlay()
        if (overlay != null && c.operation !in setOf(RemoteOperation.ENQUEUE, RemoteOperation.PLAY_NEXT,
                RemoteOperation.REMOVE, RemoteOperation.MOVE, RemoteOperation.CLEAR)) {
            val result = when {
                c.instance != overlay.row.id || c.revision != q.queueRevision ||
                    (c.operation == RemoteOperation.STOP && c.stateRevision != q.revision) -> "stale"
                c.operation == RemoteOperation.SET_PAUSED && c.paused != null && overlay.setPaused(c.paused) -> "applied"
                c.operation == RemoteOperation.SEEK && c.positionMs != null && c.positionMs >= 0 &&
                    overlay.playback.canSeek && overlay.seek(c.positionMs) -> "applied"
                c.operation == RemoteOperation.STOP && overlay.stop() -> "applied"
                else -> "unavailable"
            }
            val reply = RemoteReply(result, revision = q.revision)
            receipts[key] = Receipt(c, reply)
            return reply.copy(snapshot = status(q, 0, s))
        }
        var result = "applied"
        val after = update { latest ->
            val current = player.overlay()?.row?.id ?: player.liveInstance() ?: latest.current?.instance
            if (c.operation !in setOf(RemoteOperation.ENQUEUE, RemoteOperation.PLAY_NEXT) &&
                (c.revision != latest.queueRevision || c.instance != current ||
                    (c.operation in setOf(RemoteOperation.PLAY_NOW, RemoteOperation.NEXT, RemoteOperation.STOP, RemoteOperation.TUNE, RemoteOperation.CHOOSE_SOURCE,
                        RemoteOperation.RETRY, RemoteOperation.UNPIN, RemoteOperation.RESUME_PREVIOUS) && c.stateRevision != latest.revision))) {
                result = "stale"
                latest
            } else when (c.operation) {
                RemoteOperation.ENQUEUE, RemoteOperation.PLAY_NEXT -> if (c.action != null && latest.entries.size < PlaybackQueue.MAX_ENTRIES)
                    latest.enqueue(c.action, c.operation == RemoteOperation.PLAY_NEXT) else { result = "invalid"; latest }
                RemoteOperation.REMOVE -> if (c.entry != null) latest.remove(c.entry) else { result = "invalid"; latest }
                RemoteOperation.MOVE -> if (c.entry != null) latest.move(c.entry, c.before) else { result = "invalid"; latest }
                RemoteOperation.RETRY, RemoteOperation.RESUME_PREVIOUS, RemoteOperation.UNPIN -> {
                    val failed = latest.pending?.takeIf { it.failed }
                    val next = when {
                        failed == null && c.operation == RemoteOperation.RESUME_PREVIOUS -> latest.resumePrevious()
                        failed == null -> latest
                        c.operation == RemoteOperation.RETRY -> latest.retry()
                        c.operation == RemoteOperation.RESUME_PREVIOUS -> latest.resumePrevious()
                        c.entry == failed.entryId -> latest.chooseAnotherSource(c.entry)
                        else -> latest
                    }
                    result = if (next == latest) "unavailable" else "pending"
                    next
                }
                RemoteOperation.CHOOSE_SOURCE -> {
                    val ticket = latest.pending?.takeUnless { it.failed }?.token
                    result = if (ticket != null && c.entry != null && player.selectSource(ticket, c.entry)) "pending" else "stale"
                    latest
                }
                RemoteOperation.TUNE -> {
                    result = if (c.entry != null && c.entry.matches(Regex("[a-f0-9]{64}")) && player.tune(c.entry)) "pending" else "unavailable"
                    latest
                }
                RemoteOperation.CLEAR -> latest.clear()
                RemoteOperation.START -> if (latest.entries.isNotEmpty()) { result = "pending"; latest.startQueue() } else { result = "unavailable"; latest }
                RemoteOperation.PLAY_NOW -> if (c.action != null) { result = "pending"; latest.playNow(c.action) } else { result = "invalid"; latest }
                RemoteOperation.NEXT -> if (current != null && current == latest.current?.instance && player.liveInstance() == null && latest.pending == null && latest.completedInstance != current) {
                    val advanced = latest.advanceFromPhone(current, player.nextEpisode(current))
                    if (advanced.pending == null) { result = "unavailable"; latest } else { result = "pending"; advanced }
                } else { result = "unavailable"; latest }
                RemoteOperation.STOP -> if (current != null && player.stop(current) || latest.pending != null)
                    latest.stop() else { result = "unavailable"; latest }
                RemoteOperation.SET_PAUSED -> { if (current == null || c.paused == null || !player.setPaused(current, c.paused)) result = "unavailable"; latest }
                RemoteOperation.SEEK -> { if (current == null || c.positionMs == null || c.positionMs < 0 || !player.seek(current, c.positionMs)) result = "unavailable"; latest }
                RemoteOperation.SNAPSHOT, RemoteOperation.HEARTBEAT, RemoteOperation.NAVIGATE -> latest
            }
        }
        val reply = RemoteReply(result, revision = after.revision)
        receipts[key] = Receipt(c, reply)
        // A seek updates the TV timeline synchronously. Return that sample with its acknowledgment.
        return if (c.operation in setOf(RemoteOperation.SEEK, RemoteOperation.SET_PAUSED, RemoteOperation.NEXT, RemoteOperation.TUNE))
            reply.copy(snapshot = status(after, 0, s)) else reply
    }

    private fun snapshot(q: PlaybackQueue, offset: Int, controls: Boolean = false): RemoteSnapshot {
        val items = q.entries.drop(offset).take(50).map { row(it.id, it.action.media) }
        player.overlay()?.let { overlay ->
            return RemoteSnapshot(epoch, q.revision, q.queueRevision, overlay.row.id, overlay.row,
                null, null, true, q.entries.size, offset, items, overlay.playback,
                canAdvance = if (controls) false else null)
        }
        return RemoteSnapshot(epoch, q.revision, q.queueRevision,
        player.liveInstance() ?: q.current?.instance, player.liveRow() ?: q.current?.let { row(it.instance, it.media) } ?: player.liveInstance()?.let { RemoteRow(it, player.liveTitle().orEmpty(), null, null) }, q.continuation?.action?.mode?.name,
        q.continuation?.generation, q.parked, q.entries.size, offset,
        items, player.sample(player.liveInstance() ?: q.current?.instance),
        q.pending?.takeUnless { it.failed }?.let { player.sources(it.token) }.orEmpty(),
        q.pending != null, q.pending?.failed == true, q.pending?.takeIf { it.failed }?.entryId, q.suspended?.media?.title?.take(160),
        if (controls) q.current?.let { q.canAdvanceFromPhone(it.instance, player.nextEpisode(it.instance)) } == true && player.liveInstance() == null else null)

    }

    private fun row(id: String, media: QueueMedia) = RemoteRow(id, media.title.take(160), media.season, media.episode, media.episodeTitle)
}
