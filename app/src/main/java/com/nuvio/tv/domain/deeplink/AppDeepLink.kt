package com.nuvio.tv.domain.deeplink

sealed interface AppDeepLink {
    enum class Section(val host: String) : AppDeepLink {
        LIVE_TV("livetv"), SPORTS("sports"), CALENDAR("calendar"), SEARCH("search"),
        MOVIES("movies"), SHOWS("shows"), APPS("apps")
    }

    data class Meta(
        val type: String,
        val id: String
    ) : AppDeepLink

    data class AddonInstall(
        val manifestUrl: String
    ) : AppDeepLink

    data class Party(
        val code: String
    ) : AppDeepLink
}
