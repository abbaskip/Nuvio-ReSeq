package com.nuvio.tv.domain.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

const val CUSTOM_CATALOG_ADDON = "reseq-lists"

// Preserve the v1 sync format and the visibility of older, explicitly hidden lists.
// New AI lists keep their placement even after all original suggestions are replaced.
internal const val AI_CATALOG_PREFIX = "ai-"
internal fun isAiCatalogKey(key: String) =
    isCustomCatalogKey(key) && key.substringAfterLast('_').startsWith(AI_CATALOG_PREFIX)

fun isCustomCatalogKey(key: String) = key.startsWith("${CUSTOM_CATALOG_ADDON}_")

/** Only stable discovery metadata. Never send stream URLs, provider credentials or source hints. */
@Serializable
data class CatalogTitle(
    val id: String,
    val name: String,
    val poster: String?,
    val year: String?,
    val imdbId: String?,
    val reason: String?,
    val added: Long,
    val position: Int,
    val removed: Boolean = false,
    val released: String? = null,
    val backdrop: String? = null,
    val rating: Float? = null
) {
    fun withoutMetadata() = CatalogTitle(id, "Removed", null, null, null, null, added, position, removed = true)

    fun preview(type: ContentType) = MetaPreview(
        id = id, type = type, name = name, poster = poster, posterShape = PosterShape.POSTER,
        background = backdrop, logo = null, description = reason, releaseInfo = year, released = released,
        imdbRating = rating, genres = emptyList(), imdbId = imdbId
    )
}

@Serializable
data class CustomCatalog(
    val id: String,
    val name: String,
    val series: Boolean,
    val created: Long,
    val renamed: Long = created,
    val titles: List<CatalogTitle> = emptyList(),
    val deleted: Boolean = false,
    // Attached only while reading/editing a list. Serialized in the companion discovery record.
    @kotlinx.serialization.Transient val live: LiveCatalog? = null
) {
    val type get() = if (series) ContentType.SERIES else ContentType.MOVIE
    val key get() = catalogRowLegacyKey(CUSTOM_CATALOG_ADDON, type.toApiString(), id)
    val active get() = titles.filterNot { it.removed }
    fun row() = CatalogRow(CUSTOM_CATALOG_ADDON, "ReSeq", "", id, name, type,
        items = active.map { it.preview(type) }, hasMore = false)

    fun append(items: List<MetaPreview>, reasons: Map<String, String>, now: Long): CustomCatalog {
        require(!deleted && items.isNotEmpty())
        val ids = active.mapTo(mutableSetOf()) { it.id }
        val imdb = active.mapNotNullTo(mutableSetOf()) { it.imdbId?.takeIf(String::isNotBlank) }
        val stamp = maxOf(now, (titles.maxOfOrNull { it.added } ?: 0) + 1)
        val incoming = items.mapIndexedNotNull { i, item ->
            require(item.id.isNotBlank() && item.name.isNotBlank() &&
                (if (series) isSeriesLikeType(item.apiType) else item.apiType == "movie"))
            val alias = item.imdbId?.takeIf(String::isNotBlank)
            if (!ids.add(item.id) || (alias != null && !imdb.add(alias))) return@mapIndexedNotNull null
            CatalogTitle(item.id, item.name, item.rawPosterUrl ?: item.poster, item.releaseInfo, alias,
                reasons[item.id], stamp, i, released = item.released, backdrop = item.background, rating = item.imdbRating)
        }
        val replaced = incoming.mapTo(mutableSetOf()) { it.id }
        return copy(titles = titles.filterNot { it.id in replaced } + incoming)
    }

    // A removed title beats an old copy. Explicitly adding it again creates a newer entry.
    fun merge(other: CustomCatalog): CustomCatalog {
        require(id == other.id && series == other.series && created == other.created)
        val latest = maxOf(this, other, compareBy({ it.renamed }, { it.name }))
        if (deleted || other.deleted) return latest.copy(name = "Deleted", titles = emptyList(), deleted = true)
        val members = (titles + other.titles).groupBy { it.id }.values.map { versions ->
            if (versions.first() == versions.last()) versions.first()
            else versions.maxWith(compareBy({ it.added }, { it.removed }, { Json.encodeToString(it) }))
        }.sortedWith(compareBy({ it.added }, { it.position }, { it.id }))
        return latest.copy(titles = members)
    }
}

/** A null value is a deletion. A stale device must not restore a removed mix or search. */
@Serializable
data class DiscoveryRecord(val id: String, val updated: Long, val value: String?)

@Serializable
data class CatalogDocument(
    val version: Int,
    val lists: List<CustomCatalog>,
    val records: List<DiscoveryRecord> = emptyList()
) {
    init {
        require(version == 1 && lists.distinctBy { it.id }.size == lists.size)
        require(records.distinctBy { it.id }.size == records.size)
        lists.forEach { list ->
            require(list.id.matches(Regex("[a-zA-Z0-9-]{1,64}")) && list.name.isNotBlank() && list.name.length <= 100)
            require(list.titles.distinctBy { it.id }.size == list.titles.size)
            require(list.titles.all { it.id.isNotBlank() && it.name.isNotBlank() })
        }
    }

    fun merge(other: CatalogDocument) = CatalogDocument(1, (lists + other.lists)
        .groupBy { it.id }.values.map { it.reduce(CustomCatalog::merge) }
        .sortedWith(compareBy({ it.created }, { it.id })),
        (records + other.records).groupBy { it.id }.values.map(::mergeDiscoveryRecords)
            .sortedBy { it.id }).cleanLiveBatches()
}
