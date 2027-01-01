package com.nuvio.tv.domain.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private const val DAY = 86_400_000L
private const val PREFIX = "live-catalog:"

@Serializable
enum class CatalogInterval(val label: String, val days: Int) {
    DAILY("Daily", 1), WEEKLY("Weekly", 7), MONTHLY("Every 30 days", 30);

    fun next() = entries[(ordinal + 1) % entries.size]
}

@Serializable
data class LiveCatalog(
    val prompt: String,
    val query: DiscoveryQuery,
    val interval: CatalogInterval,
    val refreshed: Long,
    val paused: Boolean = false,
    val attempt: Long = 0,
    val claim: String? = null,
    val requested: Boolean = false,
    val failures: Int = 0,
    val retryAt: Long = 0
) {
    init {
        require(prompt.isNotBlank() && query.validationError() == null && refreshed > 0)
    }

    // Recover abandoned claims after the three-minute request timeout plus sync time.
    val nextRetry: Long get() = when {
        claim != null -> attempt + 5 * 60_000L
        retryAt > 0 -> retryAt
        attempt > 0 -> attempt + 10 * 60_000L // Older failed records have no deadline.
        else -> 0
    }

    fun due(now: Long) = !paused && when {
        nextRetry > 0 -> now >= nextRetry
        else -> requested || now - refreshed >= interval.days * DAY
    }

    fun pending(now: Long) = claim != null && now < nextRetry

    fun afterFailure(now: Long, minimumWait: Long): LiveCatalog {
        val delay = when (failures) {
            0 -> 5_000L
            1 -> 10 * 60_000L
            2 -> 30 * 60_000L
            3 -> 60 * 60_000L
            else -> 6 * 60 * 60_000L
        }
        val wait = maxOf(delay, minimumWait).coerceAtMost(Long.MAX_VALUE - now)
        return copy(claim = null, requested = false, failures = failures.coerceIn(0, 4) + 1, retryAt = now + wait)
    }

    fun resetAttempts() = copy(claim = null, attempt = 0, failures = 0, retryAt = 0, requested = false)
}

/** Refresh replaces only the generated batch. Keep exclusions and deliberate later additions. */
internal fun CustomCatalog.refreshedWith(items: List<MetaPreview>, reasons: Map<String, String>, now: Long): CustomCatalog {
    val rule = requireNotNull(live)
    val excluded = titles.filter { it.removed }
    val additions = active.filter { it.added > rule.refreshed }
    val reserved = (excluded + additions).mapTo(hashSetOf()) { it.id }
    val eligible = items.filterNot { it.id in reserved }
    if (eligible.isEmpty()) return this
    val stamp = maxOf(now, (titles.maxOfOrNull { it.added } ?: rule.refreshed) + 1, rule.refreshed + 1)
    val batch = copy(titles = emptyList()).append(eligible, reasons, stamp)
    return batch.copy(
        live = rule.resetAttempts().copy(refreshed = stamp),
        titles = batch.titles + additions.mapIndexed { i, title -> title.copy(added = stamp + 1, position = i) } + excluded
    )
}

// Keep the v1 catalog wire format readable on older ReSeq clients. They already round-trip
// discovery records, even when they don't understand a particular record prefix.
internal fun CatalogDocument.managedLists(): List<CustomCatalog> {
    val rules = records.filter { it.id.startsWith(PREFIX) }.associateBy { it.id.removePrefix(PREFIX) }
    return lists.map { list ->
        val value = rules[list.id]?.value
        if (value == null || list.deleted) list else {
            val rule = Json.decodeFromString<LiveCatalog>(value)
            require(rule.query.television == list.series)
            list.copy(live = rule)
        }
    }
}

internal fun CatalogDocument.editLists(now: Long, change: (MutableList<CustomCatalog>) -> Unit): CatalogDocument {
    val current = managedLists()
    val before = current.associateBy { it.id }
    val updated = current.toMutableList().apply(change)
    val entries = records.associateByTo(linkedMapOf()) { it.id }
    for (list in updated) {
        val rule = list.live.takeUnless { list.deleted }
        if (before[list.id]?.live == rule) continue
        require(rule == null || rule.query.television == list.series)
        val key = PREFIX + list.id
        val stamp = maxOf(now, (entries[key]?.updated ?: 0) + 1)
        entries[key] = DiscoveryRecord(key, stamp, rule?.let { Json.encodeToString(it) })
    }
    return copy(lists = updated.map { it.copy(live = null) }, records = entries.values.toList())
}

// A schedule change made offline may win by edit time while referring to an older batch.
// Preserve the latest successful generation independently of the winning schedule.
internal fun mergeDiscoveryRecords(versions: List<DiscoveryRecord>): DiscoveryRecord {
    val latest = versions.maxWith(compareBy({ it.value == null }, { it.updated }, { it.value }))
    if (latest.value == null || !latest.id.startsWith(PREFIX) || versions.all { it == latest }) return latest
    val winner = Json.decodeFromString<LiveCatalog>(latest.value)
    val refreshed = versions.maxOf { Json.decodeFromString<LiveCatalog>(requireNotNull(it.value)).refreshed }
    if (winner.refreshed == refreshed) return latest
    val combined = winner.resetAttempts().copy(refreshed = refreshed, requested = winner.requested)
    return latest.copy(value = Json.encodeToString(combined))
}

// A stale device can bring back older batches through the normal per-title union.
// The refresh timestamp acts as a lower bound without keeping every past recommendation.
internal fun CatalogDocument.cleanLiveBatches(): CatalogDocument {
    if (records.none { it.id.startsWith(PREFIX) && it.value != null }) return this
    val deleted = lists.filter { it.deleted }.mapTo(hashSetOf()) { PREFIX + it.id }
    return copy(lists = managedLists().map { list ->
        val rule = list.live ?: return@map list
        list.copy(live = null, titles = list.titles.filter { it.removed || it.added >= rule.refreshed })
    }, records = records.map { if (it.id in deleted) it.copy(value = null) else it })
}
