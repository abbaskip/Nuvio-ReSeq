package com.nuvio.tv.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import com.nuvio.tv.core.profile.ProfileManager
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class MediaCardSizesTest {
    @Test fun customPercentagesRoundTripThroughStoredWidths() {
        for (percent in 60..125) {
            val width = MediaCardSizes.widthForPercent(percent)
            assertEquals(percent, MediaCardSizes(width).posterPercent)
            assertEquals(percent, MediaCardSizes(thumbnailWidthDp = width).thumbnailPercent)
        }
        assertEquals(126, MediaCardSizes.widthForPercent(100))
        assertEquals(60, MediaCardSizes(MediaCardSizes.widthForPercent(0)).posterPercent)
        assertEquals(125, MediaCardSizes(MediaCardSizes.widthForPercent(190)).posterPercent)
    }

    private class MemoryStore : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
            transform(data.value).also { data.value = it }
    }

    @Test fun changingOneSizeKeepsTheOtherAcrossProfileChangesAndReloads() = runTest {
        val stores = mapOf(1 to MemoryStore(), 2 to MemoryStore())
        val active = MutableStateFlow(1)
        val profiles = mockk<ProfileManager> { every { activeProfileId } returns active }
        val factory = mockk<ProfileDataStoreFactory> {
            every { get(any(), "layout_settings") } answers { stores.getValue(firstArg<Int>()) }
        }
        stores.getValue(1).edit { it[intPreferencesKey("poster_card_width_dp")] = 112 }
        val prefs = LayoutPreferenceDataStore(factory, profiles)
        assertEquals(MediaCardSizes(112, 112), prefs.mediaCardSizes.first())
        prefs.setPosterCardWidthDp(137)
        assertEquals(MediaCardSizes(137, 112), prefs.mediaCardSizes.first())
        assertEquals(206, prefs.posterCardHeightDp.first())
        prefs.setThumbnailCardWidthDp(98)
        active.value = 2
        assertEquals(MediaCardSizes(), prefs.mediaCardSizes.first())
        prefs.setThumbnailCardWidthDp(150)
        assertEquals(MediaCardSizes(126, 150), prefs.mediaCardSizes.first())
        active.value = 1
        assertEquals(MediaCardSizes(137, 98), LayoutPreferenceDataStore(factory, profiles).mediaCardSizes.first())
    }

    @Test fun legacyProfilesKeepTheirSizeUntilEdited() {
        for (width in listOf(104, 112, 120, 126, 134, 140)) {
            val sizes = MediaCardSizes(width)
            assertEquals(width, sizes.thumbnailWidthDp)
            assertEquals(1f, sizes.thumbnailScale, 0f)
            val edited = sizes.copy(posterWidthDp = 98)
            assertEquals(width * 1.5f, edited.posterWidthDp * 1.5f * edited.thumbnailScale, 0.001f)
            assertEquals(sizes.thumbnailScaleFromDefault, edited.thumbnailScaleFromDefault, 0f)
        }
    }
}
