package com.nuvio.tv.domain.model

import kotlinx.serialization.Serializable

@Serializable
internal data class TvLayoutPreferences(
    val topNavigation: Boolean = false,
    val navigationOrder: List<String> = emptyList(),
    val navigationVisibility: Map<String, Boolean> = emptyMap(),
    val showsOrder: List<String> = emptyList(),
    val moviesOrder: List<String> = emptyList(),
    val collectionVisibility: Map<String, CollectionPlacement> = emptyMap(),
    val appRowsOrder: List<String> = emptyList(),
    val hiddenAppRows: Set<String> = emptySet(),
    val wallpaper: WallpaperPreferences = WallpaperPreferences(),
    val showsFeatured: FeaturedHeroPreferences = FeaturedHeroPreferences(),
    val moviesFeatured: FeaturedHeroPreferences = FeaturedHeroPreferences()
)

@Serializable
internal data class FeaturedHeroPreferences(
    val enabled: Boolean = true,
    val collectionId: String? = null,
    val unwatchedOnly: Boolean = true,
    val rotationMinutes: Int = 30,
    val catalogKey: String? = null
)

internal fun TvLayoutPreferences.featured(section: MediaHomeSection): FeaturedHeroPreferences =
    if (section == MediaHomeSection.SHOWS) showsFeatured else moviesFeatured

internal fun TvLayoutPreferences.withFeatured(
    section: MediaHomeSection,
    preferences: FeaturedHeroPreferences
): TvLayoutPreferences =
    if (section == MediaHomeSection.SHOWS) copy(showsFeatured = preferences)
    else copy(moviesFeatured = preferences)

@Serializable
internal data class CollectionPlacement(val shows: Boolean = true, val movies: Boolean = true)

@Serializable
internal enum class WallpaperSource { NONE, IMAGE, ANIMATED, GALLERY, FOLDER, REDDIT }

@Serializable
internal data class WallpaperPreferences(
    val source: WallpaperSource = WallpaperSource.NONE,
    val locations: List<String> = emptyList(),
    val subreddit: String = "",
    val rotationMinutes: Int = 30
)

internal fun <T> List<T>.orderedByKeys(order: List<String>, key: (T) -> String): List<T> {
    if (order.isEmpty()) return this
    val positions = order.withIndex().associate { (index, id) -> id to index }
    return sortedBy { positions[key(it)] ?: Int.MAX_VALUE }
}

internal fun replaceAvailableOrder(saved: List<String>, available: List<String>): List<String> =
    available + saved.filterNot(available.toHashSet()::contains)

enum class MediaHomeSection(val routeValue: String) {
    SHOWS("series"),
    MOVIES("movie");

    fun matches(type: String): Boolean = when (this) {
        SHOWS -> isSeriesLikeType(type)
        MOVIES -> type.trim().lowercase() in setOf("movie", "movies", "film")
    }

    fun matchesCatalog(type: String): Boolean = matches(type) ||
        type.trim().lowercase() in setOf("mixed", "all", "other")

    fun matches(source: CollectionSource): Boolean = when (source) {
        is AddonCatalogCollectionSource -> matchesCatalog(source.type)
        is TmdbCollectionSource -> source.sourceType == TmdbCollectionSourceType.LIST || matches(source.mediaType.value)
        is TraktCollectionSource -> matches(source.mediaType.value)
    }

    fun matches(collection: Collection): Boolean =
        collection.folders.any { folder -> folder.sources.any(::matches) }

    companion object {
        fun fromRoute(value: String?): MediaHomeSection? = entries.firstOrNull { it.routeValue == value }
    }
}
