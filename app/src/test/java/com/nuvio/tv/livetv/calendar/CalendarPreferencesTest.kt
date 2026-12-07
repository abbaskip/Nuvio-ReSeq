package com.nuvio.tv.livetv.calendar

import com.nuvio.tv.livetv.sports.Sport
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class CalendarPreferencesTest {
    @get:Rule val files = TemporaryFolder()

    @Test fun aReopenedCalendarKeepsBothChoicesForTheRightProfile() = runBlocking {
        Dispatchers.setMain(Dispatchers.Default.limitedParallelism(1))
        val job = SupervisorJob()
        val scope = CoroutineScope(job + Dispatchers.IO)
        val profileStores = listOf(71, 72).associateWith { id ->
            PreferenceDataStoreFactory.create(scope = scope) { File(files.root, "calendar_${id}.preferences_pb") }
        }
        val stores = mockk<ProfileDataStoreFactory> {
            every { get(any(), "calendar_display") } answers { profileStores.getValue(firstArg()) }
        }
        try {
            val preferences = CalendarPreferences(stores)
            val defaults = CalendarSelection(CalendarMode.DAY, CalendarFilter.ALL)
            val saved = CalendarSelection(CalendarMode.MONTH, CalendarFilter.SPORTS, allSports = true)
            assertEquals(defaults, preferences.selection(71).first())
            preferences.setMode(71, CalendarMode.WEEK)
            preferences.setMode(71, saved.mode)
            preferences.setFilter(71, saved.filter)
            preferences.setAllSports(71, true)
            withTimeout(5_000) { preferences.selection(71).first { it == saved } }

            val reopened = CalendarPreferences(stores)
            assertEquals(saved, reopened.selection(71).first())
            assertEquals(defaults, reopened.selection(72).first())
            val cricket = Sport.CRICKET
            val football = Sport.FOOTBALL
            suspend fun awaitSaved(sport: Sport?) = withTimeout(5_000) {
                while (reopened.selection(71).first() != saved.copy(quickSport = sport)) delay(25)
            }
            reopened.toggleSport(71, cricket)
            awaitSaved(cricket)
            reopened.toggleSport(71, football)
            awaitSaved(football)
            reopened.toggleSport(71, football)
            awaitSaved(null)
            reopened.toggleSport(71, cricket)
            awaitSaved(cricket)
            reopened.setFilter(71, saved.filter)
            awaitSaved(null)
            assertEquals(defaults, reopened.selection(72).first())
            stores.get(71, "calendar_display").edit { it[stringPreferencesKey("view")] = "UNKNOWN" }
            assertEquals(saved.copy(mode = CalendarMode.DAY), reopened.selection(71).first())
            val episode = CalendarItem("episode", "series/one", "Series", 1L, CalendarKind.EPISODE,
                contentId = "one", seriesAliases = setOf("tt123", "tmdb:123"), season = 2, episode = 1)
            requireNotNull(reopened.removeSeries(71, episode)).join()
            val hidden = CalendarPreferences(stores).selection(71).first().hiddenSeries
            assertEquals(setOf("one", "tt123", "tmdb:123"), hidden)
            org.junit.Assert.assertTrue(episode.copy(contentId = "other", seriesAliases = setOf("tt123")).hiddenFromCalendar(hidden))
            org.junit.Assert.assertFalse(episode.copy(kind = CalendarKind.CINEMA).hiddenFromCalendar(hidden))
            org.junit.Assert.assertFalse(episode.hiddenFromCalendar(reopened.selection(72).first().hiddenSeries))

        } finally {
            job.cancelAndJoin()
            Dispatchers.resetMain()
        }
    }
}
