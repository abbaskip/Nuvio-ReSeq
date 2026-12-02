package com.nuvio.tv.core.gemini

import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.livetv.sports.SportsGeminiCredentials
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** The protected store keeps its original name and backup identity for existing Sports keys. */
@Singleton
class GeminiAccount @Inject constructor(private val credentials: SportsGeminiCredentials, private val profiles: ProfileManager) {
    internal val revisions get() = credentials.changes
    internal fun key(profile: Int) = credentials.read(profile)
    fun configured(): Boolean = !runCatching { credentials.read(profiles.activeProfileId.value) }.getOrNull().isNullOrBlank()
    internal val activeProfile get() = profiles.activeProfileId
    suspend fun save(key: String?, profile: Int = activeProfile.value) {
        withContext(Dispatchers.IO) {
            require(activeProfile.value == profile)
            credentials.save(profile, key)
        }
    }

}
