package com.nuvio.tv.core.playbackqueue

import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
enum class QueueMode { ITEM, SEQUENCE, SHUFFLE, MIX }

@Serializable
data class SourcePin(val provider: String, val release: String, val fileIndex: Int? = null, val manifestFile: String? = null) {
    init {
        require(safeQueueId(provider) && safeQueueId(release))
        require(fileIndex == null || fileIndex >= 0)
        require(if (provider.startsWith("nntp:")) manifestFile?.matches(Regex("[0-9a-f]{64}")) == true else manifestFile == null)
    }
}

// Persist catalogue coordinates only. In particular a stream URL, portal command or addon base URL is not an ID.
internal fun queueGroupFingerprint(value: String?) = value?.takeIf { it.isNotBlank() && it.length <= 4096 }?.let {
    java.security.MessageDigest.getInstance("SHA-256").digest(it.toByteArray(Charsets.UTF_8)).joinToString("") { byte -> "%02x".format(byte) }
}

internal fun safeQueueId(id: String): Boolean = id.length in 1..512 &&
    id.replace("%3A", ":", ignoreCase = true).replace("%25", "").all { it.isLetterOrDigit() || it in ":_-." } &&
    !id.contains("..")

@Serializable
data class QueueMedia(
    val type: String,
    val contentId: String,
    val videoId: String,
    val title: String,
    val season: Int? = null,
    val episode: Int? = null,
    val episodeTitle: String? = null,
    val tvdb: String? = null,
) {
    init {
        require(safeQueueId(type) && safeQueueId(contentId) && safeQueueId(videoId))
        require(title.length <= 512 && (episodeTitle?.length ?: 0) <= 512)
        require(tvdb == null || portableTvdbContext(tvdb))
    }

    fun sameSelection(other: QueueMedia) = contentId == other.contentId && type == other.type &&
        videoId == other.videoId && (tvdb ?: "provider") == (other.tvdb ?: "provider")
}

@Serializable
data class QueueAction(
    val media: QueueMedia,
    val mode: QueueMode = QueueMode.ITEM,
    val pin: SourcePin? = null,
    val fromBeginning: Boolean = false,
    val seasonLimit: Int? = null,
    val chooseSource: Boolean = false,
    val includeWatched: Boolean = false,
    val mixDefinition: String? = null,
) {
    init { require(mixDefinition == null || (mode == QueueMode.MIX && mixDefinition.matches(Regex("[a-f0-9]{64}")))) }
}

@Serializable
data class ExplicitEntry(val id: String, val action: QueueAction)

@Serializable
data class OrderedMixPoint(val show: String, val media: QueueMedia, val finale: Boolean, val restartAt: Long? = null)

data class QueuePick(val media: QueueMedia, val ordered: OrderedMixPoint? = null)

@Serializable
data class Continuation(
    val generation: String,
    val action: QueueAction,
    val anchor: QueueMedia,
    val next: QueueMedia? = null,
    val consumed: List<String> = emptyList(),
    val bingeGroup: String? = null,
    val orderedShows: Map<String, OrderedMixPoint> = emptyMap(),
)

@Serializable
data class PlayingItem(val instance: String, val media: QueueMedia, val explicitId: String? = null, val pin: SourcePin? = null)

@Serializable
enum class LaunchOrigin { MANUAL, EXPLICIT, GENERATED, RESTORE }

@Serializable
data class PendingPlayback(
    val token: String,
    val origin: LaunchOrigin,
    val action: QueueAction,
    val entryId: String? = null,
    val resumeQueue: Boolean = false,
    val failed: Boolean = false,
    val selection: QueueMedia? = null,
    val ordered: OrderedMixPoint? = null,
)

@Serializable
data class PlaybackQueue(
    val revision: Long = 0,
    val queueRevision: Long = 0,
    val entries: List<ExplicitEntry> = emptyList(),
    val current: PlayingItem? = null,
    val continuation: Continuation? = null,
    val parked: Boolean = false,
    val pending: PendingPlayback? = null,
    val completedInstance: String? = null,
    val suspended: PlayingItem? = null,
) {
    fun enqueue(action: QueueAction, next: Boolean, id: String = uuid()): PlaybackQueue {
        if (entries.any { it.id == id }) return this
        require(entries.size < MAX_ENTRIES) { "Queue is full" }
        val item = ExplicitEntry(id, action)
        return edit(if (next) listOf(item) + entries else entries + item)
    }

    fun remove(id: String) = edit(entries.filterNot { it.id == id })

    fun move(id: String, before: String?): PlaybackQueue {
        val item = entries.firstOrNull { it.id == id } ?: return this
        if (before == id) return this
        val reordered = entries.filterNot { it.id == id }.toMutableList()
        val index = if (before == null) reordered.size else reordered.indexOfFirst { it.id == before }
        if (index < 0) return this
        reordered.add(index, item)
        return edit(reordered)
    }

    fun clear() = edit(emptyList())

    private fun edit(items: List<ExplicitEntry>): PlaybackQueue {
        if (items == entries) return this
        val head = items.firstOrNull()
        val reservation = if (pending?.entryId != null && pending.entryId != head?.id) {
            head?.let { PendingPlayback(uuid(), LaunchOrigin.EXPLICIT, it.action, it.id, pending.resumeQueue) }
        } else pending
        // A pause belongs to the retained entries. Older versions could leave an empty queue parked.
        return copy(entries = items, pending = reservation, parked = parked && entries.isNotEmpty() && items.isNotEmpty(),
            revision = revision + 1, queueRevision = queueRevision + 1)
    }

    fun playNow(action: QueueAction, token: String = uuid()) =
        copy(pending = PendingPlayback(token, LaunchOrigin.MANUAL, action), revision = revision + 1)

    fun startQueue(token: String = uuid()): PlaybackQueue {
        val head = entries.firstOrNull() ?: return this
        return copy(pending = PendingPlayback(token, LaunchOrigin.EXPLICIT, head.action, head.id, resumeQueue = true),
            revision = revision + 1)
    }

    internal val hasActiveEntries: Boolean get() = !parked && entries.isNotEmpty()

    private val hasScheduledNext: Boolean get() = hasActiveEntries || continuation?.next != null ||
        continuation?.action?.mode == QueueMode.SHUFFLE || continuation?.action?.mode == QueueMode.MIX

    private fun manualNext(next: QueueMedia?): QueueMedia? {
        val playing = current ?: return null
        val context = continuation
        if (context != null && (!context.anchor.sameSelection(playing.media) ||
                (playing.explicitId != null && context.generation != playing.instance))) return null
        val limit = context?.action?.seasonLimit
        return next?.takeIf { it.contentId == playing.media.contentId && it.type == playing.media.type &&
            !it.sameSelection(playing.media) && (limit == null || it.season == limit) }
    }

    internal fun canAdvanceFromPhone(instance: String, next: QueueMedia?): Boolean {
        if (current?.instance != instance || completedInstance == instance || pending != null) return false
        return hasScheduledNext || manualNext(next) != null
    }

    internal fun advanceFromPhone(instance: String, next: QueueMedia?): PlaybackQueue {
        if (current?.instance != instance || completedInstance == instance || pending != null) return this
        if (hasScheduledNext) return advance(instance, true)
        val target = manualNext(next) ?: return this
        return if (continuation == null) playNow(QueueAction(target, QueueMode.SEQUENCE))
            else checkpoint(instance, target).advance(instance, true)
    }

    fun advance(instance: String, allowGenerator: Boolean, token: String = uuid()): PlaybackQueue {
        if (current?.instance != instance || completedInstance == instance || pending != null) return this
        val entry = if (parked) null else entries.firstOrNull()
        val generator = continuation
        val launch = when {
            entry != null -> PendingPlayback(token, LaunchOrigin.EXPLICIT, entry.action, entry.id)
            allowGenerator && generator?.next != null ->
                PendingPlayback(token, LaunchOrigin.GENERATED, generator.action.copy(media = generator.next))
            allowGenerator && generator?.action?.mode in setOf(QueueMode.SHUFFLE, QueueMode.MIX) ->
                PendingPlayback(token, LaunchOrigin.GENERATED, requireNotNull(generator).action)
            else -> null
        }
        return copy(pending = launch, completedInstance = instance, revision = revision + 1)
    }

    fun selected(token: String, media: QueueMedia, ordered: OrderedMixPoint? = null): PlaybackQueue {
        val p = pending?.takeIf { it.token == token && !it.failed && it.selection == null } ?: return this
        return copy(pending = p.copy(selection = media, ordered = ordered), revision = revision + 1)
    }

    /** A first-frame callback must echo the reservation issued before navigation. */
    fun started(token: String, actual: QueueMedia, next: QueueMedia? = null, group: String? = null): PlaybackQueue {
        val launch = pending?.takeIf { it.token == token && !it.failed } ?: return this
        if (launch.selection != null && !launch.selection.sameSelection(actual)) return this
        if (launch.action.mode == QueueMode.ITEM && !launch.action.media.sameSelection(actual)) return this
        if (launch.entryId != null && entries.firstOrNull()?.id != launch.entryId) return this
        val context = when {
            launch.origin == LaunchOrigin.RESTORE -> continuation?.let {
                if (it.generation == (current ?: suspended)?.instance) it.copy(generation = token) else it
            }
            launch.origin == LaunchOrigin.GENERATED -> continuation?.copy(anchor = actual, next = next, consumed = (continuation.consumed + actual.videoId).takeLast(MAX_ENTRIES))
            launch.origin == LaunchOrigin.EXPLICIT && launch.action.mode == QueueMode.ITEM -> continuation
            launch.action.mode != QueueMode.ITEM -> Continuation(token, launch.action, actual, next, listOf(actual.videoId))
            actual.episode != null -> Continuation(token, launch.action.copy(mode = QueueMode.SEQUENCE), actual, next)
            else -> null
        }
        val pickedGroup = if (group != null && launch.action.mode == QueueMode.MIX && context != null)
            context.copy(bingeGroup = group) else context
        val order = launch.ordered?.takeIf { launch.action.mode == QueueMode.MIX && it.media.sameSelection(actual) }
        val committedContext = if (pickedGroup != null && order != null) {
            val points = (pickedGroup.orderedShows - order.show).entries.toList().takeLast(MAX_ENTRIES - 1).associate { it.key to it.value }
            pickedGroup.copy(orderedShows = points + (order.show to order))
        } else pickedGroup
        val explicit = if (launch.origin == LaunchOrigin.RESTORE) (current ?: suspended)?.explicitId else launch.entryId
        return copy(current = PlayingItem(token, actual, explicit, launch.action.pin), continuation = committedContext,
            entries = if (launch.entryId != null) entries.drop(1) else entries,
            queueRevision = queueRevision + if (launch.entryId != null) 1 else 0,
            parked = parked && !launch.resumeQueue, pending = null, suspended = null, completedInstance = null, revision = revision + 1)
    }

    fun resumeContinuation(token: String = uuid()): PlaybackQueue {
        val instance = current?.instance ?: return this
        if (completedInstance != instance || pending != null || continuation == null) return this
        return copy(completedInstance = null).advance(instance, true, token)
    }

    fun retry(): PlaybackQueue {
        val failed = pending?.takeIf { it.failed } ?: return this
        return copy(pending = failed.copy(token = uuid(), failed = false), revision = revision + 1)
    }

    fun resumePrevious(): PlaybackQueue {
        val prior = current ?: suspended ?: return this
        if (pending?.failed != true && !(pending == null && current == null && suspended != null)) return this
        return copy(pending = PendingPlayback(uuid(), LaunchOrigin.RESTORE, QueueAction(prior.media, pin = prior.pin)),
            revision = revision + 1)
    }

    fun chooseAnotherSource(id: String?): PlaybackQueue {
        if (id == null) {
            val launch = pending?.takeIf { it.failed && it.entryId == null } ?: return this
            return copy(pending = launch.copy(token = uuid(), failed = false, action = launch.action.copy(pin = null, chooseSource = true)),
                revision = revision + 1)
        }
        val head = entries.firstOrNull()?.takeIf { it.id == id } ?: return this
        val changed = head.copy(action = head.action.copy(pin = null, chooseSource = true))
        return edit(listOf(changed) + entries.drop(1)).startQueue()
    }

    fun checkpoint(instance: String, next: QueueMedia?): PlaybackQueue {
        val ctx = continuation ?: return this
        if (current?.instance != instance || (current.explicitId != null && ctx.generation != instance) ||
            !ctx.anchor.sameSelection(current.media) || ctx.next == next) return this
        return copy(continuation = ctx.copy(next = next), revision = revision + 1)
    }

    fun failed(token: String): PlaybackQueue = pending?.takeIf { it.token == token && !it.failed }?.let {
        copy(pending = it.copy(failed = true), revision = revision + 1)
    } ?: this

    fun cancel(token: String) = if (pending?.token == token) copy(pending = null, revision = revision + 1) else this

    fun stop() = copy(current = null, suspended = null, continuation = null, parked = entries.isNotEmpty(), pending = null,
        completedInstance = null, revision = revision + 1)

    fun recover() = copy(suspended = current ?: suspended, current = null, pending = null, completedInstance = null,
        parked = entries.isNotEmpty(), revision = revision + 1)

    companion object {
        const val MAX_ENTRIES = 500
        fun uuid(): String = UUID.randomUUID().toString()
    }
}

