package com.nuvio.tv.updater

import android.content.Intent
import android.content.pm.PackageInstaller
import io.mockk.every
import io.mockk.just
import io.mockk.mockkObject
import io.mockk.Runs
import io.mockk.unmockkObject
import io.mockk.verify
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28], application = android.app.Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class UpdateInstallCancellationTest {
    @Test fun tvStartsAForegroundSessionAndMobileKeepsTheFileInstaller() {
        val context = RuntimeEnvironment.getApplication()
        val apk = File(context.filesDir, "manual.apk")
        mockkObject(ApkInstaller)
        try {
            every { ApkInstaller.install(context, apk, false, false) } just Runs
            every { ApkInstaller.launchSystemInstaller(context, apk) } just Runs
            installManualUpdate(context, apk, tv = true)
            verify(exactly = 1) { ApkInstaller.install(context, apk, false, false) }
            verify(exactly = 0) { ApkInstaller.launchSystemInstaller(any(), any()) }
            installManualUpdate(context, apk, tv = false)
            verify(exactly = 1) { ApkInstaller.launchSystemInstaller(context, apk) }
            verify(exactly = 1) { ApkInstaller.install(context, apk, false, false) }
        } finally {
            unmockkObject(ApkInstaller)
        }
    }

    @Test fun tvFallsBackWhenSessionCreationFails() {
        val context = RuntimeEnvironment.getApplication()
        val apk = File(context.filesDir, "manual.apk")
        mockkObject(ApkInstaller)
        try {
            every { ApkInstaller.install(context, apk, false, false) } throws SecurityException()
            every { ApkInstaller.launchSystemInstaller(context, apk) } just Runs
            installManualUpdate(context, apk, tv = true)
            verify(exactly = 1) { ApkInstaller.launchSystemInstaller(context, apk) }
        } finally {
            unmockkObject(ApkInstaller)
        }
    }

    @Test fun foregroundConfirmationUsesTheSessionPrompt() {
        val context = RuntimeEnvironment.getApplication()
        val apk = File(context.filesDir, "manual.apk")
        val intent = callback(apk, PackageInstaller.STATUS_PENDING_USER_ACTION, false, false)
            .putExtra(Intent.EXTRA_INTENT, Intent("confirm.session"))
        UpdateInstallResultReceiver().onReceive(context, intent)
        val launched = org.robolectric.Shadows.shadowOf(context).nextStartedActivity
        assertEquals("confirm.session", launched.action)
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK, launched.flags and Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    @Test fun missingSessionPromptFallsBackOnlyForManualInstalls() {
        val context = RuntimeEnvironment.getApplication()
        val apk = File(context.filesDir, "waiting.apk").apply { writeText("pending") }
        mockkObject(ApkInstaller)
        try {
            every { ApkInstaller.launchSystemInstaller(context, apk) } just Runs
            val receiver = UpdateInstallResultReceiver()
            receiver.onReceive(context, callback(apk, PackageInstaller.STATUS_PENDING_USER_ACTION, true, false))
            verify(exactly = 0) { ApkInstaller.launchSystemInstaller(any(), any()) }
            receiver.onReceive(context, callback(apk, PackageInstaller.STATUS_PENDING_USER_ACTION, false, false))
            verify(exactly = 1) { ApkInstaller.launchSystemInstaller(context, apk) }
        } finally {
            unmockkObject(ApkInstaller)
        }
    }

    @Test fun cancellationNeverStartsAnotherInstallerAndPreservesTheDownload() {
        val context = RuntimeEnvironment.getApplication()
        val directory = File(context.filesDir, "updates").apply { mkdirs() }
        val apk = File(directory, "cancelled.apk").apply { writeText("available for user retry") }
        mockkObject(ApkInstaller)
        try {
            every { ApkInstaller.install(any(), any(), any(), any()) } just Runs
            every { ApkInstaller.launchSystemInstaller(any(), any()) } just Runs
            for (background in listOf(false, true)) {
                for (withMetadata in listOf(false, true)) {
                    UpdateInstallResultReceiver().onReceive(context, callback(apk,
                        PackageInstaller.STATUS_FAILURE_ABORTED, background, withMetadata))
                }
            }
            verify(exactly = 0) { ApkInstaller.install(any(), any(), any(), any()) }
            verify(exactly = 0) { ApkInstaller.launchSystemInstaller(any(), any()) }
            assertEquals("available for user retry", apk.readText())
        } finally {
            unmockkObject(ApkInstaller)
        }
    }

    @Test fun genuineFailuresRetainMetadataRetryAndForegroundSystemFallback() {
        val context = RuntimeEnvironment.getApplication()
        val directory = File(context.filesDir, "updates").apply { mkdirs() }
        val apk = File(directory, "failed.apk").apply { writeText("available for retry") }
        mockkObject(ApkInstaller)
        try {
            every { ApkInstaller.install(any(), any(), any(), any()) } just Runs
            every { ApkInstaller.launchSystemInstaller(any(), any()) } just Runs
            UpdateInstallResultReceiver().onReceive(context,
                callback(apk, PackageInstaller.STATUS_FAILURE_STORAGE, false, true))
            verify(exactly = 1) { ApkInstaller.install(context, apk, false, false) }
            UpdateInstallResultReceiver().onReceive(context,
                callback(apk, PackageInstaller.STATUS_FAILURE_STORAGE, false, false))
            verify(exactly = 1) { ApkInstaller.launchSystemInstaller(context, apk) }
            assertEquals("available for retry", apk.readText())
        } finally {
            unmockkObject(ApkInstaller)
        }
    }

    @Test fun idleUpdateKeepsItsTagOnRetryAndLeavesConfirmationForTheBanner() {
        val context = RuntimeEnvironment.getApplication()
        val directory = File(context.filesDir, "updates").apply { mkdirs() }
        val apk = File(directory, "idle.apk").apply { writeText("ready for confirmation") }
        val tag = "v2.0.0"
        mockkObject(ApkInstaller)
        try {
            every { ApkInstaller.install(context, apk, true, false, tag) } just Runs
            val intent = callback(apk, PackageInstaller.STATUS_FAILURE_STORAGE, true, true)
                .putExtra("com.nuvio.tv.updater.AUTO_INSTALL_TAG", tag)
            UpdateInstallResultReceiver().onReceive(context, intent)
            verify(exactly = 1) { ApkInstaller.install(context, apk, true, false, tag) }

            intent.putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
            UpdateInstallResultReceiver().onReceive(context, intent)
            verify(exactly = 1) { ApkInstaller.install(context, apk, true, false, tag) }
            verify(exactly = 0) { ApkInstaller.launchSystemInstaller(any(), any()) }
            assertEquals("ready for confirmation", apk.readText())
        } finally {
            unmockkObject(ApkInstaller)
        }
    }

    private fun callback(apk: File, status: Int, background: Boolean, withMetadata: Boolean) =
        Intent().putExtra(PackageInstaller.EXTRA_STATUS, status)
            .putExtra("com.nuvio.tv.updater.APK_PATH", apk.absolutePath)
            .putExtra("com.nuvio.tv.updater.BACKGROUND", background)
            .putExtra("com.nuvio.tv.updater.WITH_DEX_METADATA", withMetadata)
}
