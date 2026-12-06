package com.nuvio.tv.ui.screens.player

import android.content.Context
import android.view.Surface
import androidx.annotation.Keep

@Keep
internal object MpvAndroidSurface {
    private var initialized = false

    @Synchronized fun initialize(context: Context) {
        if (initialized) return
        System.loadLibrary("nuviompvsurface")
        check(initializeCore(context.applicationContext)) { "Failed to initialize Android services for libmpv" }
        initialized = true
    }

    private external fun initializeCore(context: Context): Boolean
    external fun retain(surface: Surface): Long
    external fun release(reference: Long)
}
