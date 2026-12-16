package com.nuvio.tv.updater

import android.app.Application
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.Context
import android.os.Build
import com.nuvio.tv.core.player.PlayerSessionTracker
import com.nuvio.tv.livetv.record.LiveTvRecording
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28, 35], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class UpdateIdleInstallTest {
    @Test fun idleInstallWaitsForBothPlaybackAndRecordingsToEnd() {
        val entry = mockk<UpdateJobService.UpdateJobEntryPoint>()
        val recordings = MutableStateFlow<List<LiveTvRecording>>(emptyList())
        every { entry.liveTvRecorder().recordings } returns recordings
        val session = PlayerSessionTracker.open()
        try {
            assertTrue(UpdateJobService.deferTvInstall(entry))
        } finally {
            session.close()
        }
        val recording = mockk<LiveTvRecording>()
        every { recording.isRecording } returns true
        recordings.value = listOf(recording)
        assertTrue(UpdateJobService.deferTvInstall(entry))
        recordings.value = emptyList()
        assertFalse(UpdateJobService.deferTvInstall(entry))
    }

    @Test fun launcherCatchUpWaitsForNetworkAndCoalescesRepeatedResumes() {
        val context = mockk<Context>()
        val scheduler = mockk<JobScheduler>()
        val job = slot<JobInfo>()
        every { context.packageName } returns "io.github.abbaskip.nuvioreseq"
        every { context.getSystemService(Context.JOB_SCHEDULER_SERVICE) } returns scheduler
        every { scheduler.getPendingJob(any()) } answers { if (job.isCaptured) job.captured else null }
        every { scheduler.schedule(capture(job)) } returns JobScheduler.RESULT_SUCCESS
        repeat(3) { UpdateJobService.scheduleCheckNow(context) }
        verify(exactly = 1) { scheduler.schedule(any()) }
        assertNotNull(job.captured.requiredNetwork)
        assertFalse(job.captured.isRequireDeviceIdle)
    }

    @Test fun idleInstallationRequiresBothPlatformSupportAndPermission() {
        val context = mockk<Context>()
        val scheduler = mockk<JobScheduler>()
        val job = slot<JobInfo>()
        every { context.packageName } returns "io.github.abbaskip.nuvioreseq"
        every { context.getSystemService(Context.JOB_SCHEDULER_SERVICE) } returns scheduler
        every { scheduler.schedule(capture(job)) } returns JobScheduler.RESULT_SUCCESS
        val pm = mockk<android.content.pm.PackageManager>()
        every { context.packageManager } returns pm
        every { pm.canRequestPackageInstalls() } returns false
        UpdateJobService.scheduleIdleInstall(context)
        verify(exactly = 0) { scheduler.schedule(any()) }

        every { pm.canRequestPackageInstalls() } returns true
        UpdateJobService.scheduleIdleInstall(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            verify(exactly = 1) { scheduler.schedule(any()) }
            assertTrue(job.captured.isRequireDeviceIdle)
            assertTrue(job.captured.isPersisted)
            assertEquals(UpdateJobService::class.java.name, job.captured.service.className)
        } else {
            verify(exactly = 0) { scheduler.schedule(any()) }
        }
    }
}
