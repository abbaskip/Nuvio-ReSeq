package com.nuvio.tv.livetv.sync

import com.nuvio.tv.data.local.HomeRowPlacement
import com.nuvio.tv.domain.model.CollectionPlacement
import com.nuvio.tv.domain.model.TvLayoutPreferences
import com.nuvio.tv.domain.model.WallpaperPreferences
import com.nuvio.tv.domain.model.WallpaperSource
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class DriveTvLayoutTest {
    private val layout = TvLayoutPreferences(
        topNavigation = true,
        navigationOrder = listOf("search", "movies"),
        navigationVisibility = mapOf("home" to false),
        showsOrder = listOf("collection_series"),
        moviesOrder = listOf("collection_movies"),
        collectionVisibility = mapOf("series" to CollectionPlacement(movies = false)),
        appRowsOrder = listOf("next.app"),
        hiddenAppRows = setOf("channel.example"),
        wallpaper = WallpaperPreferences(WallpaperSource.GALLERY, listOf("content://files/1"), rotationMinutes = 15)
    )

    @Test fun homeAndTvLayoutRoundTripTogether() {
        val profile = DriveHomeProfile("TV", rows = HomeRowPlacement(listOf("collection_movies")), tvLayout = layout)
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

    @Test fun independentChangesMergeAcrossDevices() {
        val base = DriveHomeProfile("TV", tvLayout = layout)
        val changedOrder = layout.copy(showsOrder = listOf("collection_new", "collection_series"))
        val changedWallpaper = layout.wallpaper.copy(rotationMinutes = 60)
        val local = base.copy(tvLayout = changedOrder)
        val remote = base.copy(tvLayout = layout.copy(wallpaper = changedWallpaper))
        assertEquals(changedOrder.copy(wallpaper = changedWallpaper), mergeDriveHomeProfile(base, local, remote).tvLayout)
    }
}
