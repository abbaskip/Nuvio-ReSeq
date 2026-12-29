package com.nuvio.tv.launcher

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.nuvio.tv.MainActivity

/** The enabled launcher icon is a MainActivity subclass. Targeting MainActivity
 * directly would open a second navigation stack on top of the running player. */
class TvLinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.data
        if (intent.action == Intent.ACTION_VIEW && uri?.scheme == "nuvio") {
            val launcher = packageManager.getLeanbackLaunchIntentForPackage(packageName)
                ?: Intent(this, MainActivity::class.java)
            startActivity(Intent(Intent.ACTION_VIEW, uri).apply {
                component = launcher.component
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            })
        }
        finish()
    }
}
