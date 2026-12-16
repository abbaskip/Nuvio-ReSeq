package com.nuvio.tv.launcher

sealed interface RecommendationTarget {
    data class Movie(val id: String, val title: String) : RecommendationTarget
    data class Series(val id: String) : RecommendationTarget
    data class Search(val query: String) : RecommendationTarget
}

internal fun TvTile.recommendationTarget(): RecommendationTarget {
    val title = label.trim().take(180)
    if (imdb != null && imdb.matches(Regex("tt[0-9]{7,10}"))) {
        if (kind == "movie") return RecommendationTarget.Movie(imdb, title)
        if (kind == "series") return RecommendationTarget.Series(imdb)
    }
    return RecommendationTarget.Search(title)
}
