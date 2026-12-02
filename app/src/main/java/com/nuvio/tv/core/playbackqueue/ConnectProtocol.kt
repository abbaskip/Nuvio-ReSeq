package com.nuvio.tv.core.playbackqueue

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.UUID

/** Network input never selects the issuer, subject, profile or enrolled device keys. */
internal data class VerifiedDirectory(
    val issuer: String, val subject: String, val profile: String,
    val localKey: String, val activeKeys: Set<String>, val approvedKeys: Set<String>,
    val checkedAt: Long, val validUntil: Long, val unlocked: Boolean,
) {
    fun permits(peerKey: String, now: Long) = enrolled(peerKey, now) && peerKey in approvedKeys
    fun enrolled(peerKey: String, now: Long) = issuer.startsWith("https://") && subject.isNotBlank() &&
        profile.isNotBlank() && unlocked && now >= checkedAt && now < validUntil &&
        now - checkedAt < 15 * 60_000L && localKey != peerKey &&
        localKey in activeKeys && peerKey in activeKeys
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
        DataOutputStream(output).run { writeInt(bytes.size); write(bytes); flush() }
    }
}

@Serializable
internal enum class RemoteOperation { SNAPSHOT, HEARTBEAT, ENQUEUE, PLAY_NEXT, REMOVE, MOVE, CLEAR, START, PLAY_NOW, STOP, NEXT, SET_PAUSED, SEEK, TUNE, CHOOSE_SOURCE, RETRY, UNPIN, RESUME_PREVIOUS }

@Serializable
internal data class RemoteCommand(
    val major: Int = 1, val session: String, val epoch: String, val id: String,
    val operation: RemoteOperation, val revision: Long? = null, val instance: String? = null, val stateRevision: Long? = null,
    val action: QueueAction? = null, val entry: String? = null, val before: String? = null,
    val paused: Boolean? = null, val positionMs: Long? = null, val offset: Int = 0,
)

@Serializable
internal data class RemoteRow(val id: String, val title: String, val season: Int?, val episode: Int?)

@Serializable
internal data class RemoteSource(val id: String, val label: String)

@Serializable
internal data class RemoteSnapshot(
    val epoch: String, val revision: Long, val queueRevision: Long, val instance: String?,
    val current: RemoteRow?, val context: String?, val contextGeneration: String?, val parked: Boolean,
    val total: Int, val offset: Int, val items: List<RemoteRow>,
    val playback: RemotePlayback = RemotePlayback(), val sources: List<RemoteSource> = emptyList(),
    val pending: Boolean = false, val failed: Boolean = false, val failedEntry: String? = null, val resumeTitle: String? = null,
)

@Serializable
internal data class RemoteReply(val result: String, val session: String? = null, val snapshot: RemoteSnapshot? = null, val revision: Long? = null)

@Serializable
internal data class RemotePlayback(val playing: Boolean = false, val position: Long = 0, val duration: Long = 0,
    val canPause: Boolean = false, val canSeek: Boolean = false, val live: Boolean = false)

internal interface RemotePlayer {
    fun sample(instance: String?): RemotePlayback = RemotePlayback()
    fun sources(ticket: String): List<RemoteSource> = emptyList()
    fun selectSource(ticket: String, id: String): Boolean = false
    fun tune(channel: String): Boolean = false
    fun liveInstance(): String? = null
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
    private val directory: () -> VerifiedDirectory?,
    private val now: () -> Long,
    private val player: RemotePlayer,
    private val requestApproval: (String) -> Unit = {},
) {
    val epoch = UUID.randomUUID().toString()
    private data class Session(val key: String, val issuer: String, val subject: String, val profile: String,
        val localKey: String, val created: Long, var window: Long, var count: Int = 0)
    private data class Receipt(val command: RemoteCommand, val reply: RemoteReply)
    private val sessions = mutableMapOf<String, Session>()
    private val receipts = mutableMapOf<Pair<String, String>, Receipt>()

    @Synchronized fun attach(peer: String, major: Int): RemoteReply {
        val proof = directory() ?: return RemoteReply("denied")
        if (major != 1 || !proof.enrolled(peer, now())) return RemoteReply("denied")
        if (!proof.permits(peer, now())) {
            requestApproval(peer)
            return RemoteReply("approval_required")
        }
        sessions.keys.toList().filterNot { valid(it, sessions[it]?.key.orEmpty()) }.forEach(::disconnect)
        if (sessions.size >= 4) return RemoteReply("busy")
        val id = UUID.randomUUID().toString()
        sessions[id] = Session(peer, proof.issuer, proof.subject, proof.profile, proof.localKey, now(), now())
        return RemoteReply("attached", id, snapshot(read(), 0))
    }

    @Synchronized fun observe(session: String, peer: String): RemoteReply =
        if (valid(session, peer)) RemoteReply("changed", snapshot = snapshot(read(), 0)) else RemoteReply("denied")

    @Synchronized fun disconnect(session: String) {
        sessions.remove(session)
        receipts.keys.removeAll { it.first == session }
    }

    private fun valid(id: String, peer: String): Boolean {
        val s = sessions[id] ?: return false
        val proof = directory() ?: return false
        return s.key == peer && proof.permits(peer, now()) && s.issuer == proof.issuer &&
            s.subject == proof.subject && s.profile == proof.profile && s.localKey == proof.localKey &&
            now() - s.created in 0 until 86_400_000L
    }

    @Synchronized fun command(peer: String, c: RemoteCommand): RemoteReply {
        if (c.major != 1 || c.epoch != epoch || !valid(c.session, peer)) return RemoteReply("denied")
        if (runCatching { UUID.fromString(c.id).toString() }.getOrNull() != c.id) return RemoteReply("invalid")
        val s = sessions.getValue(c.session)
        if (now() - s.window >= 1000L) { s.window = now(); s.count = 0 }
        if (++s.count > 20) return RemoteReply("rate_limited")
        val q = read()
        if (c.operation == RemoteOperation.HEARTBEAT) return RemoteReply("alive", snapshot = snapshot(q, 0))
        if (c.operation == RemoteOperation.SNAPSHOT) {
            if (c.offset !in 0..q.entries.size || c.offset > 0 && c.revision != q.queueRevision) return RemoteReply("stale")
            return RemoteReply("ok", snapshot = snapshot(q, c.offset))
        }
        val key = c.session to c.id
        receipts[key]?.let { return if (it.command == c) it.reply else RemoteReply("collision") }
        if (receipts.size >= 4096) return RemoteReply("reconnect")
        var result = "applied"
        val after = update { latest ->
            val current = latest.current?.instance ?: player.liveInstance()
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
                RemoteOperation.NEXT -> if (current != null && latest.pending == null && latest.completedInstance != current) {
                    val advanced = latest.advance(current, true)
                    if (advanced.pending == null) { result = "unavailable"; latest } else { result = "pending"; advanced }
                } else { result = "unavailable"; latest }
                RemoteOperation.STOP -> if (current != null && player.stop(current) || latest.pending != null)
                    latest.stop() else { result = "unavailable"; latest }
                RemoteOperation.SET_PAUSED -> { if (current == null || c.paused == null || !player.setPaused(current, c.paused)) result = "unavailable"; latest }
                RemoteOperation.SEEK -> { if (current == null || c.positionMs == null || c.positionMs < 0 || !player.seek(current, c.positionMs)) result = "unavailable"; latest }
                RemoteOperation.SNAPSHOT, RemoteOperation.HEARTBEAT -> latest
            }
        }
        val reply = RemoteReply(result, revision = after.revision)
        receipts[key] = Receipt(c, reply)
        return reply
    }

    private fun snapshot(q: PlaybackQueue, offset: Int) = RemoteSnapshot(epoch, q.revision, q.queueRevision,
        q.current?.instance ?: player.liveInstance(), q.current?.let { row(it.instance, it.media) } ?: player.liveInstance()?.let { RemoteRow(it, player.liveTitle().orEmpty(), null, null) }, q.continuation?.action?.mode?.name,
        q.continuation?.generation, q.parked, q.entries.size, offset,
        q.entries.drop(offset).take(50).map { row(it.id, it.action.media) }, player.sample(q.current?.instance ?: player.liveInstance()),
        q.pending?.takeUnless { it.failed }?.let { player.sources(it.token) }.orEmpty(),
        q.pending != null, q.pending?.failed == true, q.pending?.takeIf { it.failed }?.entryId, q.suspended?.media?.title?.take(160))

    private fun row(id: String, media: QueueMedia) = RemoteRow(id, media.title.take(160), media.season, media.episode)
}
