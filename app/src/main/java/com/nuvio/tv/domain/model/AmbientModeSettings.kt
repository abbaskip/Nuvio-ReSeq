package com.nuvio.tv.domain.model

enum class ScreensaverSource { CATALOGS, PHOTOS, FOLDER, SYSTEM }

data class AmbientModeSettings(
    val enabled: Boolean = true,
    val timeoutMinutes: Int = DEFAULT_TIMEOUT_MINUTES,
    val catalogKeys: List<String> = emptyList(),
    val photoUris: Set<String> = emptySet(),
    val photoFolder: Boolean = false
) {
    val source: ScreensaverSource
        get() = when {
            !enabled -> ScreensaverSource.SYSTEM
            photoUris.isEmpty() -> ScreensaverSource.CATALOGS
            photoFolder -> ScreensaverSource.FOLDER
            else -> ScreensaverSource.PHOTOS
        }

    companion object {
        const val DEFAULT_TIMEOUT_MINUTES = 5
        const val MAX_CATALOGS = 3
        val TIMEOUT_OPTIONS_MINUTES = listOf(1, 2, 5, 10, 15, 30)
    }
}
