package com.nuvio.tv.core.network

import com.nuvio.tv.BuildConfig

internal fun nuvioUserAgent(mobile: Boolean, version: String): String {
    val product = if (mobile) "Nuvio" else "NuvioTV"
    return "$product/${version.ifBlank { "dev" }}"
}

internal val defaultNuvioUserAgent = nuvioUserAgent(BuildConfig.FLAVOR == "mobile", BuildConfig.VERSION_NAME)
