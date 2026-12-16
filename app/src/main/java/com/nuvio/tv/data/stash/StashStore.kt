package com.nuvio.tv.data.stash

import android.content.Context
import com.nuvio.tv.core.profile.ProfileScopedCredentialStore
import com.nuvio.tv.core.profile.ProtectedProfilePreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Singleton
class StashStore @Inject constructor(@ApplicationContext context: Context) : ProfileScopedCredentialStore {
    private val preferences = ProtectedProfilePreferences(context, "stash_lan", "com.nuvio.tv.stash.v1")

    internal suspend fun read(profileId: Int): StashConnection? = withContext(Dispatchers.IO) {
        preferences.read(profileId)?.let { Json.decodeFromString<StashConnection>(it) }
    }

    internal suspend fun save(profileId: Int, connection: StashConnection?) = withContext(Dispatchers.IO) {
        preferences.write(profileId, connection?.let { Json.encodeToString(it) })
    }

    override fun removeProfile(profileId: Int) = preferences.write(profileId, null)
    override fun clearAllProfiles() = preferences.clear()
}
