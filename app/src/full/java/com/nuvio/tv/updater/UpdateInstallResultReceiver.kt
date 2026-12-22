package com.nuvio.tv.updater

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.util.Log
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private const val TAG = "UpdateInstall"

/**
 * Receives the outcome of an update install session. A confirmation request is shown only for installs the user
 * started; a background install that still needs confirmation is dropped and the downloaded APK waits for the banner.
 * A failed session is retried without dex metadata, then falls back to the system installer screen.
 * Cancelled sessions retain the downloaded APK for a later user-initiated retry.
 */
class UpdateInstallResultReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        val background = intent.getBooleanExtra(EXTRA_BACKGROUND, false)
        val autoInstallTag = intent.getStringExtra(EXTRA_AUTO_INSTALL_TAG)
        val withDexMetadata = intent.getBooleanExtra(EXTRA_WITH_DEX_METADATA, false)
        val apkFile = intent.getStringExtra(EXTRA_APK_PATH)?.let(::File)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        Log.i(TAG, "Session $sessionId status=$status background=$background dm=$withDexMetadata message=$message")

        when (status) {
            PackageInstaller.STATUS_SUCCESS -> {
                apkFile?.takeIf {
                    it.lastModified() == intent.getLongExtra(EXTRA_APK_MODIFIED, -1) &&
                        it.length() == intent.getLongExtra(EXTRA_APK_SIZE, -1)
                }?.let { UpdateFiles(File(context.filesDir, "updates")).completed(it) }
                if (background && autoInstallTag != null) {
                    val result = goAsync()
                    CoroutineScope(Dispatchers.IO).launch {
                        try { UpdatePreferences(context).setAutoInstalledTag(autoInstallTag) }
                        finally { result.finish() }
                    }
                }
            }
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                if (background) {
                    runCatching { context.packageManager.packageInstaller.abandonSession(sessionId) }
                } else {
                    runCatching {
                        val confirm = checkNotNull(confirmationIntent(intent)) { "Missing install confirmation" }
                        context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }.onFailure {
                        Log.w(TAG, "Install confirmation screen unavailable", it)
                        runCatching { context.packageManager.packageInstaller.abandonSession(sessionId) }
                        retryAfterFailure(context, apkFile, background = false, withDexMetadata = false)
                    }
                }
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateRelaunchReceiver.cancelReopen(context)
            else -> retryAfterFailure(context, apkFile, background, withDexMetadata, autoInstallTag)
        }
    }

    private fun retryAfterFailure(context: Context, apkFile: File?, background: Boolean, withDexMetadata: Boolean, autoInstallTag: String? = null) {
        if (!background) UpdateRelaunchReceiver.cancelReopen(context)
        if (apkFile == null || !apkFile.exists()) return
        runCatching {
            when {
                withDexMetadata -> ApkInstaller.install(context, apkFile, background, withDexMetadata = false, autoInstallTag = autoInstallTag)
                !background -> ApkInstaller.launchSystemInstaller(context, apkFile)
            }
        }.onFailure { Log.w(TAG, "Update install retry failed", it) }
    }

    private fun confirmationIntent(intent: Intent): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_INTENT)
        }

    companion object {
        private const val EXTRA_APK_PATH = "com.nuvio.tv.updater.APK_PATH"
        private const val EXTRA_APK_MODIFIED = "com.nuvio.tv.updater.APK_MODIFIED"
        private const val EXTRA_APK_SIZE = "com.nuvio.tv.updater.APK_SIZE"
        private const val EXTRA_BACKGROUND = "com.nuvio.tv.updater.BACKGROUND"
        private const val EXTRA_AUTO_INSTALL_TAG = "com.nuvio.tv.updater.AUTO_INSTALL_TAG"
        private const val EXTRA_WITH_DEX_METADATA = "com.nuvio.tv.updater.WITH_DEX_METADATA"

        fun statusReceiver(
            context: Context,
            sessionId: Int,
            apkFile: File,
            background: Boolean,
            withDexMetadata: Boolean,
            autoInstallTag: String?
        ): PendingIntent {
            val intent = Intent(context, UpdateInstallResultReceiver::class.java)
                .putExtra(EXTRA_APK_PATH, apkFile.absolutePath)
                .putExtra(EXTRA_APK_MODIFIED, apkFile.lastModified())
                .putExtra(EXTRA_APK_SIZE, apkFile.length())
                .putExtra(EXTRA_BACKGROUND, background)
                .putExtra(EXTRA_AUTO_INSTALL_TAG, autoInstallTag)
                .putExtra(EXTRA_WITH_DEX_METADATA, withDexMetadata)
            // The installer adds the status extras, so the intent has to stay mutable.
            val mutableFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            return PendingIntent.getBroadcast(
                context,
                sessionId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or mutableFlag
            )
        }
    }
}
