package com.nuvio.tv.updater

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.util.Log
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.player.PlayerSessionTracker
import com.nuvio.tv.core.util.hasPendingJob
import com.nuvio.tv.core.util.scheduleSafely
import com.nuvio.tv.livetv.record.LiveTvRecorder
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

private const val TAG = "UpdateJobs"
private const val JOB_ID_CHECK = 10_020
private const val JOB_ID_INSTALL = 10_021
private const val JOB_ID_CHECK_NOW = 10_022

/**
 * Background update work. The periodic job checks for a new release and downloads it, so the banner can offer an
 * install without waiting for the download. On Android 12+, with automatic installs enabled, a second job installs the
 * downloaded update while the device is idle, without a confirmation screen.
 *
 * Dependencies are obtained via Hilt EntryPoint since JobService is not a supported Hilt injection target.
 */
class UpdateJobService : JobService() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface UpdateJobEntryPoint {
        fun updateRepository(): UpdateRepository
        fun updatePreferences(): UpdatePreferences
        fun updateDownloadStore(): UpdateDownloadStore
        fun liveTvRecorder(): LiveTvRecorder
    }

    private val running = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val entryPoint = EntryPointAccessors.fromApplication(applicationContext, UpdateJobEntryPoint::class.java)
        running[params.jobId] = CoroutineScope(Dispatchers.Main).launch {
            // A failed check, download or install asks for a retry with backoff instead of waiting for the next run.
            var retry = false
            try {
                withContext(Dispatchers.IO) {
                    when (params.jobId) {
                        JOB_ID_CHECK, JOB_ID_CHECK_NOW -> checkAndDownload(entryPoint)
                        JOB_ID_INSTALL -> retry = installDownloaded(entryPoint)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: NoEligibleUpdateException) {
                Log.d(TAG, e.message.orEmpty())
            } catch (e: Exception) {
                Log.w(TAG, "Update job ${params.jobId} failed", e)
                retry = true
            }
            running.remove(params.jobId)
            jobFinished(params, retry)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params.jobId)?.cancel()
        return true // reschedule on stop
    }

    private suspend fun checkAndDownload(entryPoint: UpdateJobEntryPoint) {
        val preferences = entryPoint.updatePreferences()
        val downloadStore = entryPoint.updateDownloadStore()
        downloadStore.clearIfInstalled()
        val update = entryPoint.updateRepository()
            .getLatestUpdate(scheduled = BuildConfig.FLAVOR == "full")?.getOrThrow() ?: return
        if (!VersionUtils.isRemoteNewer(update.tag, BuildConfig.VERSION_NAME)) return
        // Banner-only checks keep no installer on disk. Download when the user chooses Install.
        if (!preferences.automaticDownloadsActive()) return
        downloadStore.download(update).getOrThrow()
        Log.d(TAG, "Downloaded ${update.tag} in the background")
        if (preferences.automaticDownloadsActive()) {
            scheduleIdleInstall(applicationContext)
        }
    }

    /** Device idle can include a TV recording or paused video. Keep the APK and retry at a later idle window. */
    private suspend fun installDownloaded(entryPoint: UpdateJobEntryPoint): Boolean {
        val preferences = entryPoint.updatePreferences()
        if (!canInstallSilently(applicationContext)) return false
        val (tag, apkFile) = entryPoint.updateDownloadStore().pendingInstall() ?: return false
        if (!preferences.automaticDownloadsActive()) return false
        if (BuildConfig.FLAVOR == "full" && deferTvInstall(entryPoint)) return true
        Log.d(TAG, "Installing $tag while the device is idle")
        ApkInstaller.install(applicationContext, apkFile, background = true, autoInstallTag = tag)
        return false
    }

    companion object {
        internal fun deferTvInstall(entryPoint: UpdateJobEntryPoint): Boolean =
            PlayerSessionTracker.hasBulkPlayback || entryPoint.liveTvRecorder().recordings.value.any { it.isRecording }

        /** Silent self-updates need Android 12+ and the "install unknown apps" permission. */
        fun canInstallSilently(context: Context): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && ApkInstaller.canRequestPackageInstalls(context)

        fun schedulePeriodicCheck(context: Context, intervalMs: Long) {
            val scheduler = context.jobScheduler()
            if (runCatching { scheduler.getPendingJob(JOB_ID_CHECK)?.intervalMillis }.getOrNull() == intervalMs) return
            val job = JobInfo.Builder(JOB_ID_CHECK, ComponentName(context, UpdateJobService::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(intervalMs)
                .setPersisted(true)
                .build()
            scheduler.scheduleSafely(job)
        }

        /** Downloads a newer release found by the in-app check without waiting for the next periodic run. */
        fun scheduleCheckNow(context: Context) {
            val scheduler = context.jobScheduler()
            if (scheduler.hasPendingJob(JOB_ID_CHECK_NOW)) return
            val job = JobInfo.Builder(JOB_ID_CHECK_NOW, ComponentName(context, UpdateJobService::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .build()
            scheduler.scheduleSafely(job)
        }

        fun cancelPeriodicCheck(context: Context) {
            context.jobScheduler().cancel(JOB_ID_CHECK)
        }

        fun scheduleIdleInstall(context: Context) {
            if (!canInstallSilently(context)) return
            val scheduler = context.jobScheduler()
            if (scheduler.hasPendingJob(JOB_ID_INSTALL)) return
            val job = JobInfo.Builder(JOB_ID_INSTALL, ComponentName(context, UpdateJobService::class.java))
                .setRequiresDeviceIdle(true)
                .setPersisted(true)
                .build()
            scheduler.scheduleSafely(job)
        }

        fun cancelAutomaticUpdate(context: Context) {
            context.jobScheduler().cancel(JOB_ID_CHECK_NOW)
            context.jobScheduler().cancel(JOB_ID_INSTALL)
        }

        private fun Context.jobScheduler(): JobScheduler =
            getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
    }
}
