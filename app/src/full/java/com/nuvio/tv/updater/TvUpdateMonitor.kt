package com.nuvio.tv.updater

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Keep one timer while TV Home is visible. The persisted network job also runs when Android stops Home. */
internal suspend fun monitorTvUpdates(
    checks: Flow<RecordedCheck?>,
    ui: Flow<UpdateUiState>,
    onResult: suspend (RecordedCheck) -> Unit,
    requestCheck: () -> Unit,
    now: () -> Long = System::currentTimeMillis
) {
    val schedule = ui.map { state ->
        state.checkFrequency.takeUnless {
            state.isChecking || state.isDownloading || state.showUnknownSourcesDialog
        }
    }.distinctUntilChanged()
    combine(schedule, checks) { frequency, check -> frequency to check }.collectLatest { (frequency, check) ->
        val wait = frequency?.remainingMs(check?.timeMs ?: 0L, now()) ?: return@collectLatest
        if (check != null) onResult(check)
        delay(wait)
        // JobScheduler coalesces requests and waits for connectivity. A new result cancels this delay.
        while (true) {
            requestCheck()
            delay(TimeUnit.MINUTES.toMillis(15))
        }
    }
}

/** A background result must not reopen a dismissed tag or replace a foreground installation. */
internal fun UpdateUiState.withRecordedCheck(
    check: RecordedCheck,
    installedVersion: String,
    downloadedPath: String?
): UpdateUiState {
    if (checkFrequency == UpdateCheckFrequency.NEVER || check.beta != beta ||
        isChecking || isDownloading || showUnknownSourcesDialog) return this
    val newer = check.release?.takeIf { VersionUtils.isRemoteNewer(it.tag, installedVersion) }
    if (newer == update) return this
    val visible = newer != null && UpdateBannerPolicy.shouldShow(
        isRemoteNewer = true, force = false, bannerEnabled = updateBannerEnabled,
        dismissedTag = check.ignoredTag, updateTag = newer.tag
    )
    return copy(
        update = newer,
        isUpdateAvailable = newer != null,
        downloadedApkPath = downloadedPath.takeIf { newer != null },
        showBanner = visible || (newer == null && installedUpdate != null),
        errorMessage = null
    )
}
