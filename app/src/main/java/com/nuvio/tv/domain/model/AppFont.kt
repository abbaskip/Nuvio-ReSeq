package com.nuvio.tv.domain.model

enum class AppFont(val displayName: String) {
    ROBOTO_CONDENSED("Roboto Condensed"),
    INTER("Inter"),
    DM_SANS("DM Sans"),
    OPEN_SANS("Open Sans");

    companion object {
        val Default = ROBOTO_CONDENSED
    }
}
