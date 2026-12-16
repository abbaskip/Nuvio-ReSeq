package com.nuvio.tv.updater

import com.nuvio.tv.updater.model.AppUpdate
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TvUpdateMonitorTest {
    private val interval = TimeUnit.HOURS.toMillis(12)
    private val update = AppUpdate("v2.1.0", "ReSeq", "Notes", null, "tv.apk", "https://example.invalid/tv.apk", 100)
    private val check = RecordedCheck(100, update, beta = false, ignoredTag = null)
    private val initial = UpdateUiState(beta = false)

    @Test fun openLauncherReceivesJobResultAndResetsDeadlineWithoutRestart() = runTest {
        val checks = MutableStateFlow<RecordedCheck?>(check.copy(release = null))
        val ui = MutableStateFlow(initial)
        var requests = 0
        backgroundScope.launch {
            monitorTvUpdates(checks, ui, { ui.value = ui.value.withRecordedCheck(it, "2.0.0", null) },
                { requests++ }, { 100 + currentTime })
        }
        runCurrent()
        advanceTimeBy(interval - 1)
        assertEquals(0, requests)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, requests)
        checks.value = check.copy(timeMs = 100 + currentTime)
        runCurrent()
        assertTrue(ui.value.showBanner)
        assertEquals(update, ui.value.update)
        advanceTimeBy(interval - 1)
        assertEquals(1, requests)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(2, requests)
    }

    @Test fun resumeCatchesUpAfterSleepAndNeverCancelsRetries() = runTest {
        val checks = MutableStateFlow<RecordedCheck?>(check)
        val ui = MutableStateFlow(initial.copy(checkFrequency = UpdateCheckFrequency.NEVER))
        var requests = 0
        var results = 0
        val watch = backgroundScope.launch {
            monitorTvUpdates(checks, ui, { results++ }, { requests++ }, { 100 + 3 * interval + currentTime })
        }
        runCurrent()
        assertEquals(0, requests)
        assertEquals(0, results)
        ui.value = initial.copy(checkFrequency = UpdateCheckFrequency.DAILY)
        runCurrent()
        assertEquals(1, requests)
        assertEquals(1, results)
        ui.value = initial.copy(checkFrequency = UpdateCheckFrequency.NEVER)
        advanceTimeBy(interval)
        assertEquals(1, requests)
        ui.value = initial
        runCurrent()
        assertEquals(2, requests)
        watch.cancel()
        advanceTimeBy(interval)
        assertEquals(2, requests)
    }

    @Test fun busyLauncherDefersNewResultUntilManualDownloadFinishes() = runTest {
        val checks = MutableStateFlow<RecordedCheck?>(null)
        val ui = MutableStateFlow(initial.copy(isDownloading = true))
        backgroundScope.launch {
            monitorTvUpdates(checks, ui, { ui.value = ui.value.withRecordedCheck(it, "2.0.0", "/tv.apk") },
                { fail("check should not be due") }, { 100 + currentTime })
        }
        runCurrent()
        checks.value = check
        runCurrent()
        assertFalse(ui.value.showBanner)
        ui.value = initial
        runCurrent()
        assertTrue(ui.value.showBanner)
        assertEquals("/tv.apk", ui.value.downloadedApkPath)
    }

    @Test fun respectsChannelDismissalsAndExplicitInstallPrompts() {
        assertSame(initial, initial.withRecordedCheck(check.copy(beta = true), "2.0.0", null))
        val ignored = initial.withRecordedCheck(check.copy(ignoredTag = update.tag), "2.0.0", null)
        assertFalse(ignored.showBanner)
        assertTrue(ignored.isUpdateAvailable)
        val next = check.copy(release = update.copy(tag = "v2.2.0"), ignoredTag = update.tag)
        assertTrue(ignored.withRecordedCheck(next, "2.0.0", null).showBanner)
        assertFalse(initial.copy(updateBannerEnabled = false).withRecordedCheck(check, "2.0.0", null).showBanner)
        val forced = ignored.copy(showBanner = true)
        assertSame(forced, forced.withRecordedCheck(check.copy(ignoredTag = update.tag), "2.0.0", null))
        for (busy in listOf(initial.copy(isDownloading = true), initial.copy(isChecking = true),
            initial.copy(showUnknownSourcesDialog = true), initial.copy(checkFrequency = UpdateCheckFrequency.NEVER))) {
            assertSame(busy, busy.withRecordedCheck(check, "2.0.0", null))
        }
        val withdrawn = forced.withRecordedCheck(check.copy(release = null), "2.0.0", null)
        assertNull(withdrawn.update)
        assertFalse(withdrawn.showBanner)
        assertFalse(initial.withRecordedCheck(check, "2.1.0", null).showBanner)
    }

    @Test fun clockChangesAndAlwaysHaveBoundedDeadlines() {
        assertEquals(0L, UpdateCheckFrequency.ALWAYS.remainingMs(0, 123))
        assertEquals(0L, UpdateCheckFrequency.ALWAYS.remainingMs(124, 123))
        assertEquals(interval, UpdateCheckFrequency.ALWAYS.remainingMs(123, 123))
        assertNull(UpdateCheckFrequency.NEVER.remainingMs(123, 123))
        assertEquals(1L, UpdateCheckFrequency.DAILY.remainingMs(123, 123 + 2 * interval - 1))
    }
}
