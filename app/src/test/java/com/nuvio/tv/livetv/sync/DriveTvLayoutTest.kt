package com.nuvio.tv.livetv.sync

import com.nuvio.tv.data.local.HomeRowPlacement
import com.nuvio.tv.domain.model.CollectionPlacement
import com.nuvio.tv.domain.model.FeaturedHeroPreferences
import com.nuvio.tv.domain.model.HomeRowsPreferences
import com.nuvio.tv.domain.model.TvLayoutPreferences
import com.nuvio.tv.domain.model.WallpaperPreferences
import com.nuvio.tv.domain.model.WallpaperSource
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class DriveTvLayoutTest {
    private val layout = TvLayoutPreferences(
        topNavigation = true,
        navigationOrder = listOf("search", "home", "movies", "flick_pick"),
        navigationVisibility = mapOf("home" to true, "flick_pick" to true),
        showsOrder = listOf("collection_series", HomeRowsPreferences.UPCOMING, HomeRowsPreferences.CONTINUE_WATCHING),
        moviesOrder = listOf(HomeRowsPreferences.UPCOMING, "collection_movies", HomeRowsPreferences.CONTINUE_WATCHING),
        hiddenShowsCatalogs = setOf("first_series_catalog", HomeRowsPreferences.CONTINUE_WATCHING),
        hiddenMoviesCatalogs = setOf("second_movie_catalog", HomeRowsPreferences.UPCOMING),
        homeRows = HomeRowsPreferences(
            selectedOnly = true, selectedRows = setOf(HomeRowsPreferences.CONTINUE_WATCHING, "collection_series"),
            recommendationVisibility = mapOf("next.app" to true), recentlyWatchedChannels = true
        ),
        homeButtonDestination = "movies",
        collectionVisibility = mapOf("series" to CollectionPlacement(movies = false)),
        appRowsOrder = listOf("next.app"),
        hiddenAppRows = setOf("channel.example"),
        showsFeatured = FeaturedHeroPreferences(collectionId = "series", rotationMinutes = 60),
        moviesFeatured = FeaturedHeroPreferences(enabled = false, catalogKey = "addon_movie_catalog", unwatchedOnly = false),
        wallpaper = WallpaperPreferences(WallpaperSource.GALLERY, listOf("content://files/1"), rotationMinutes = 15)
    )

    @Test fun homeAndTvLayoutRoundTripTogether() {
        val profile = DriveHomeProfile("TV", rows = HomeRowPlacement(listOf("collection_movies")), tvLayout = layout)
        val backup = DriveHomeBackup(1, mapOf(1 to profile))
        val decoded = decodeDriveHomeBackup(Json.encodeToString(DriveHomeBackup.serializer(), backup))
        assertEquals(profile, decoded[1])
    }

    @Test fun commonsCategoryAndRotationSurviveBackup() {
        val wallpaper = WallpaperPreferences(source = WallpaperSource.WIKIMEDIA,
            commonsCategory = "Featured pictures of skylines", rotationMinutes = 5)
        val profile = DriveHomeProfile("TV", tvLayout = layout.copy(wallpaper = wallpaper))
        val backup = DriveHomeBackup(1, mapOf(1 to profile))
        val decoded = decodeDriveHomeBackup(Json.encodeToString(DriveHomeBackup.serializer(), backup))
        assertEquals(profile, decoded[1])
    }

    @Test fun olderBackupPreservesLayoutAndNewBackupCanResetIt() {
        val old = decodeDriveHomeBackup("""{"format":1,"profiles":{"1":{"name":"TV"}}}""").getValue(1)
        val local = old.copy(tvLayout = layout)
        assertEquals(layout, old.forLocalProfile(local).tvLayout)
        assertEquals(layout, mergeDriveHomeProfile(null, local, old).tvLayout)
        val reset = old.copy(tvLayout = TvLayoutPreferences())
        assertEquals(reset.tvLayout, reset.forLocalProfile(local).tvLayout)
    }

    @Test fun previousLayoutBackupUsesDefaultFeaturedSettings() {
        val profile = decodeDriveHomeBackup(
            """{"format":1,"profiles":{"1":{"name":"TV","tvLayout":{"topNavigation":true}}}}"""
        ).getValue(1)
        assertEquals(TvLayoutPreferences(topNavigation = true), profile.tvLayout)
    }

    @Test fun independentCatalogVisibilityMergesAcrossDevices() {
        val base = DriveHomeProfile("TV", tvLayout = layout)
        val shows = layout.hiddenShowsCatalogs + "another_series_catalog"
        val movies = emptySet<String>()
        val local = base.copy(tvLayout = layout.copy(hiddenShowsCatalogs = shows))
        val remote = base.copy(tvLayout = layout.copy(hiddenMoviesCatalogs = movies))
        assertEquals(layout.copy(hiddenShowsCatalogs = shows, hiddenMoviesCatalogs = movies),
            mergeDriveHomeProfile(base, local, remote).tvLayout)
    }

    @Test fun homeSelectionAndHomeButtonDestinationMergeIndependently() {
        val base = DriveHomeProfile("TV", tvLayout = layout)
        val rows = layout.homeRows.copy(recentlyWatchedChannels = false)
        val local = base.copy(tvLayout = layout.copy(homeRows = rows))
        val remote = base.copy(tvLayout = layout.copy(homeButtonDestination = "shows"))
        assertEquals(layout.copy(homeRows = rows, homeButtonDestination = "shows"),
            mergeDriveHomeProfile(base, local, remote).tvLayout)
    }

    @Test fun independentFeaturedSectionsMergeAcrossDevices() {
        val base = DriveHomeProfile("TV", tvLayout = layout)
        val shows = layout.showsFeatured.copy(collectionId = "new-series")
        val movies = layout.moviesFeatured.copy(enabled = true)
        val local = base.copy(tvLayout = layout.copy(showsFeatured = shows))
        val remote = base.copy(tvLayout = layout.copy(moviesFeatured = movies))
        assertEquals(layout.copy(showsFeatured = shows, moviesFeatured = movies),
            mergeDriveHomeProfile(base, local, remote).tvLayout)
    }

    @Test fun independentChangesMergeAcrossDevices() {
        val base = DriveHomeProfile("TV", tvLayout = layout)
        val changedOrder = layout.copy(showsOrder = listOf("collection_new", "collection_series"))
        val changedWallpaper = layout.wallpaper.copy(rotationMinutes = 60)
        val local = base.copy(tvLayout = changedOrder)
        val remote = base.copy(tvLayout = layout.copy(wallpaper = changedWallpaper))
        assertEquals(changedOrder.copy(wallpaper = changedWallpaper), mergeDriveHomeProfile(base, local, remote).tvLayout)
    }
}
