package com.nuvio.tv.updater

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.R
import com.nuvio.tv.updater.model.AppUpdate
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "UpdateInstall"

data class UpdateUiState(
    val isChecking: Boolean = false,
    val update: AppUpdate? = null,
    val isUpdateAvailable: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadProgress: Float? = null,
    val downloadedApkPath: String? = null,
    val showBanner: Boolean = false,
    val showUnknownSourcesDialog: Boolean = false,
    val errorMessage: String? = null,
    val feedbackMessage: String? = null,
    val updateBannerEnabled: Boolean = true,
    val beta: Boolean = VersionUtils.isPrerelease(BuildConfig.VERSION_NAME),
    val checkFrequency: UpdateCheckFrequency = UpdateCheckFrequency.ALWAYS,
    val autoInstallEnabled: Boolean = false,
    val autoInstallSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
    val autoInstallNoticeEnabled: Boolean = true,
    /** Release installed automatically since the last launch, shown in the banner until dismissed. */
    val installedUpdate: AppUpdate? = null
)

@HiltViewModel
class UpdateViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val updateRepository: UpdateRepository,
    private val updatePreferences: UpdatePreferences,
    private val downloadStore: UpdateDownloadStore
) : ViewModel() {

    private val _uiState = MutableStateFlow(UpdateUiState())
    val uiState: StateFlow<UpdateUiState> = _uiState.asStateFlow()
    private var updateCheckJob: Job? = null
    private val initialization: Job

    init {
        viewModelScope.launch {
            updatePreferences.downloadedUpdate.collect { download ->
                val update = _uiState.value.update
                val path = if (download != null && update?.tag == download.tag) {
                    downloadStore.downloadedFileFor(update)?.absolutePath
                } else null
                _uiState.update { if (it.update == update) it.copy(downloadedApkPath = path) else it }
            }
        }
        initialization = viewModelScope.launch {
            val channel = updatePreferences.beta.first()
            _uiState.update { it.copy(beta = channel) }
            val enabled = updatePreferences.updateBannerEnabled.first()
            val autoInstallEnabled = updatePreferences.autoInstallEnabled.first()
            val autoInstallNoticeEnabled = updatePreferences.autoInstallNoticeEnabled.first()
            _uiState.update {
                it.copy(
                    updateBannerEnabled = enabled,
                    autoInstallEnabled = autoInstallEnabled,
                    autoInstallNoticeEnabled = autoInstallNoticeEnabled
                )
            }
            downloadStore.clearIfInstalled()
            consumeAutoInstalledUpdate()
            syncBackgroundJobs()
            if (!BuildConfig.IS_DEBUG_BUILD) {
                checkForUpdates(force = false, showNoUpdateFeedback = false)
            }
        }
    }

    /** Called from the TV activity on resume, including returns from other launcher apps. */
    internal suspend fun monitorWhileResumed() {
        if (BuildConfig.IS_DEBUG_BUILD || BuildConfig.FLAVOR != "full") return
        initialization.join()
        monitorTvUpdates(
            checks = updatePreferences.recordedCheck,
            ui = uiState,
            onResult = { check ->
                val release = check.release
                if (release != uiState.value.update) {
                    val path = release?.let { downloadStore.downloadedFileFor(it)?.absolutePath }
                    _uiState.update { it.withRecordedCheck(check, BuildConfig.VERSION_NAME, path) }
                }
            },
            requestCheck = { UpdateJobService.scheduleCheckNow(context) }
        )
    }

    fun checkForUpdates(force: Boolean, showNoUpdateFeedback: Boolean) {
        if (_uiState.value.isDownloading) return
        if (!force && _uiState.value.checkFrequency == UpdateCheckFrequency.NEVER) return

        updateCheckJob?.cancel()
        updateCheckJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isChecking = true,
                    showBanner = false,
                    showUnknownSourcesDialog = false,
                    errorMessage = null,
                    feedbackMessage = null
                )
            }

            val dismissedTag = updatePreferences.ignoredTag.first()
            val result = updateRepository.getLatestUpdate(force)
            if (result == null || (!force && _uiState.value.checkFrequency == UpdateCheckFrequency.NEVER)) {
                _uiState.update { it.copy(isChecking = false) }
                return@launch
            }

            result
                .onSuccess { update ->
                    val remoteNewer = VersionUtils.isRemoteNewer(update.tag, BuildConfig.VERSION_NAME)
                    val downloadedFile = if (remoteNewer) downloadStore.downloadedFileFor(update) else null
                    // The release just installed carries the notes the "updated" banner can show.
                    val installedUpdate = _uiState.value.installedUpdate?.let { installed ->
                        if (installed.tag == update.tag) update else installed
                    }
                    if (remoteNewer && !BuildConfig.IS_DEBUG_BUILD && updatePreferences.automaticDownloadsActive()) {
                        if (downloadedFile != null) UpdateJobService.scheduleIdleInstall(context)
                        else UpdateJobService.scheduleCheckNow(context)
                    }
                    val shouldShow = UpdateBannerPolicy.shouldShow(
                        isRemoteNewer = remoteNewer,
                        force = force,
                        bannerEnabled = _uiState.value.updateBannerEnabled,
                        dismissedTag = dismissedTag,
                        updateTag = update.tag
                    )

                    _uiState.update { state ->
                        state.copy(
                            isChecking = false,
                            update = update.takeIf { remoteNewer },
                            isUpdateAvailable = remoteNewer,
                            isDownloading = false,
                            downloadProgress = null,
                            downloadedApkPath = downloadedFile?.absolutePath,
                            showBanner = shouldShow || installedUpdate != null,
                            installedUpdate = installedUpdate,
                            showUnknownSourcesDialog = false,
                            errorMessage = null,
                            feedbackMessage = if (showNoUpdateFeedback && !remoteNewer) {
                                context.getString(R.string.update_latest_version)
                            } else {
                                null
                            }
                        )
                    }
                }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            isChecking = false,
                            update = null,
                            isUpdateAvailable = false,
                            isDownloading = false,
                            downloadProgress = null,
                            downloadedApkPath = null,
                            showBanner = it.installedUpdate != null,
                            showUnknownSourcesDialog = false,
                            errorMessage = null,
                            feedbackMessage = if (showNoUpdateFeedback) {
                                if (error is NoEligibleUpdateException) {
                                    context.getString(R.string.update_latest_version)
                                } else {
                                    error.message ?: context.getString(R.string.update_error_check_failed)
                                }
                            } else {
                                null
                            }
                        )
                    }
                }
        }
    }

    fun dismissBanner() {
        val state = _uiState.value
        _uiState.update {
            it.copy(
                showBanner = false,
                showUnknownSourcesDialog = false,
                errorMessage = null,
                installedUpdate = null
            )
        }
        val tag = state.update?.tag
        if (tag != null) {
            viewModelScope.launch {
                updatePreferences.setIgnoredTag(tag)
            }
        }
    }

    fun dismissUnknownSourcesDialog() {
        _uiState.update { it.copy(showUnknownSourcesDialog = false) }
    }

    fun consumeFeedbackMessage() {
        _uiState.update { it.copy(feedbackMessage = null) }
    }

    fun setUpdateBannerEnabled(enabled: Boolean) {
        val changed = _uiState.value.updateBannerEnabled != enabled
        _uiState.update {
            it.copy(
                updateBannerEnabled = enabled,
                showBanner = if (enabled) it.showBanner else false,
                showUnknownSourcesDialog = if (enabled) it.showUnknownSourcesDialog else false
            )
        }
        viewModelScope.launch {
            updatePreferences.setUpdateBannerEnabled(enabled)
            syncBackgroundJobs()
            if (enabled && changed && !BuildConfig.IS_DEBUG_BUILD) {
                checkForUpdates(force = false, showNoUpdateFeedback = false)
            }
        }
    }

    fun switchChannel() {
        val state = _uiState.value
        if (state.isDownloading) return
        updateCheckJob?.cancel()
        viewModelScope.launch {
            updateRepository.setBeta(!state.beta)
            _uiState.update { it.copy(beta = !state.beta, update = null, isUpdateAvailable = false,
                showBanner = false, downloadedApkPath = null, isChecking = false, feedbackMessage = null) }
            checkForUpdates(force = false, showNoUpdateFeedback = false)
        }
    }

    fun setCheckFrequency(frequency: UpdateCheckFrequency) {
        viewModelScope.launch {
            val wasPaused = _uiState.value.checkFrequency == UpdateCheckFrequency.NEVER
            updatePreferences.setCheckFrequency(frequency)
            syncBackgroundJobs()
            if (wasPaused) scheduleAutomaticUpdate()
        }
    }

    fun downloadUpdate() {
        val update = _uiState.value.update ?: return

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isDownloading = true,
                    downloadProgress = 0f,
                    errorMessage = null
                )
            }

            val result = withContext(Dispatchers.IO) {
                downloadStore.download(update) { downloaded, total ->
                    val progress = if (total != null && total > 0) {
                        (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                    } else {
                        null
                    }
                    _uiState.update { it.copy(downloadProgress = progress) }
                }
            }

            result
                .onSuccess { file ->
                    _uiState.update {
                        it.copy(
                            isDownloading = false,
                            downloadProgress = null,
                            downloadedApkPath = file.absolutePath,
                            errorMessage = null
                        )
                    }
                    installUpdateOrRequestPermission()
                }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            isDownloading = false,
                            downloadProgress = null,
                            downloadedApkPath = null,
                            errorMessage = error.message ?: context.getString(R.string.update_error_download_failed),
                            showBanner = true
                        )
                    }
                }
        }
    }

    fun installUpdateOrRequestPermission() {
        val apkPath = _uiState.value.downloadedApkPath ?: return
        val apkFile = File(apkPath)
        if (!apkFile.exists()) {
            _uiState.update {
                it.copy(
                    downloadedApkPath = null,
                    errorMessage = context.getString(R.string.update_error_apk_missing),
                    showBanner = true
                )
            }
            return
        }

        if (!ApkInstaller.canRequestPackageInstalls(context)) {
            _uiState.update { it.copy(showUnknownSourcesDialog = true, showBanner = true) }
            return
        }

        _uiState.update { it.copy(showUnknownSourcesDialog = false, errorMessage = null) }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { ApkInstaller.launchSystemInstaller(context, apkFile) }
                .recoverCatching { error ->
                    Log.w(TAG, "Could not open the system installer, trying an APK-only session", error)
                    ApkInstaller.install(context, apkFile, background = false, withDexMetadata = false)
                }
                .onFailure { error ->
                    Log.w(TAG, "Could not start the install session", error)
                    _uiState.update {
                        it.copy(errorMessage = error.localizedMessage ?: context.getString(R.string.error_generic), showBanner = true)
                    }
                }
        }
    }

    // Shows the "updated" banner once after the idle job installed a release, then forgets it.
    private suspend fun consumeAutoInstalledUpdate() {
        val tag = updatePreferences.autoInstalledTag.first() ?: return
        // Still older than the installed version means the install has not happened yet.
        if (VersionUtils.isRemoteNewer(tag, BuildConfig.VERSION_NAME)) return
        updatePreferences.setAutoInstalledTag(null)
        if (VersionUtils.isRemoteNewer(BuildConfig.VERSION_NAME, tag)) return
        if (!_uiState.value.autoInstallNoticeEnabled) return
        val installed = AppUpdate(
            tag = tag,
            title = tag,
            notes = "",
            releaseUrl = null,
            assetName = "",
            assetUrl = "",
            assetSizeBytes = null
        )
        _uiState.update { it.copy(installedUpdate = installed, showBanner = true) }
    }

    fun setAutoInstallNoticeEnabled(enabled: Boolean) {
        _uiState.update { it.copy(autoInstallNoticeEnabled = enabled) }
        viewModelScope.launch { updatePreferences.setAutoInstallNoticeEnabled(enabled) }
    }

    fun setAutoInstallEnabled(enabled: Boolean) {
        _uiState.update { it.copy(autoInstallEnabled = enabled) }
        viewModelScope.launch {
            updatePreferences.setAutoInstallEnabled(enabled)
            syncBackgroundJobs()
            if (enabled) scheduleAutomaticUpdate()
        }
    }

    fun scheduleAutomaticUpdate() {
        val state = _uiState.value
        if (!BuildConfig.IS_DEBUG_BUILD && state.autoInstallEnabled && state.checkFrequency != UpdateCheckFrequency.NEVER) {
            UpdateJobService.scheduleCheckNow(context)
        }
    }

    private suspend fun syncBackgroundJobs() {
        val frequency = updatePreferences.checkFrequency.first()
        _uiState.update { it.copy(checkFrequency = frequency) }
        if (BuildConfig.IS_DEBUG_BUILD) return
        val state = _uiState.value
        val interval = frequency.backgroundIntervalMs
        if (interval != null) {
            UpdateJobService.schedulePeriodicCheck(context, interval)
        } else {
            UpdateJobService.cancelPeriodicCheck(context)
        }
        if (!state.autoInstallEnabled || interval == null) UpdateJobService.cancelAutomaticUpdate(context)
    }

    fun openUnknownSourcesSettings() {
        listOfNotNull(
            ApkInstaller.buildUnknownSourcesSettingsIntent(context),
            Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ).any { runCatching { context.startActivity(it) }.isSuccess }
    }
}
