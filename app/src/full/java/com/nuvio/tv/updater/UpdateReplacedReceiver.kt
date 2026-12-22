package com.nuvio.tv.updater

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.launcher.HomeMode
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@AndroidEntryPoint
class UpdateReplacedReceiver : BroadcastReceiver() {
    @Inject lateinit var downloads: UpdateDownloadStore
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val result = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (BuildConfig.FLAVOR == "full") {
                    runCatching { HomeMode.checkAfterUpdate(context) }
                        .onFailure { Log.w("UpdateInstall", "Could not check TV Home after update", it) }
                }
                downloads.clearIfInstalled()
            } finally {
                result.finish()
            }
        }
    }
}
