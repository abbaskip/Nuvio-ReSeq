package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.nuvio.tv.core.profile.ProfileCipher
import com.nuvio.tv.core.streams.streamSourceKey
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl

internal val privateSourceKeys = stringSetPreferencesKey("private_source_hashes")
internal fun privateHashes(base: String) = setOf(streamSourceKey(base), streamSourceKey(base.lowercase()))

@Serializable
private class PrivateSources(val pin: String, val urls: List<String>)

internal enum class PrivateChange { ADD, RESTORE, REMOVE }
internal class WrongPrivatePin : Exception()
internal class PrivatePinLocked : Exception()

/** Device-local only. Never return the decrypted list to a normal add-on observer.
 * The protected value and the public list change in one transaction, even on process death. */
internal class PrivateHomeStore(
    private val preferences: AddonPreferences,
    private val cipher: ProfileCipher
) {
    @Inject constructor(preferences: AddonPreferences) :
        this(preferences, ProfileCipher("com.nuvio.tv.privatehome.v1"))

    private val vault = stringPreferencesKey("private_home")
    private val attempts = intPreferencesKey("private_attempts")
    private val retryAt = longPreferencesKey("private_retry_at")

    suspend fun configured(owner: Int) = preferences.privateStore(owner).data.first()[vault] != null

    suspend fun access(
        owner: Int,
        pin: String,
        setup: Boolean = false,
        change: PrivateChange? = null,
        url: String? = null,
        onPublicChange: (String) -> Unit = {}
    ): List<String> = withContext(Dispatchers.IO) {
        require(pin.length == 4 && pin.all { it in '0'..'9' })
        var publicChange: String? = null
        var result: List<String>? = null
        preferences.privateStore(owner).edit { prefs ->
            val now = System.currentTimeMillis()
            if ((prefs[retryAt] ?: 0L) > now) throw PrivatePinLocked()
            val existing = prefs[vault]?.let { Json.decodeFromString<PrivateSources>(cipher.decrypt(owner, it)) }
            check(setup == (existing == null))
            if (existing != null && existing.pin != pin) {
                val count = (prefs[attempts] ?: 0) + 1
                if (count >= 5) prefs[retryAt] = now + 30_000L
                prefs[attempts] = count % 5
                return@edit
            }
            prefs.remove(attempts)
            prefs.remove(retryAt)
            var urls = existing?.urls.orEmpty()
            if (change != null) {
                val base = preferences.canonicalizeUrl(requireNotNull(url))
                require(base.startsWith("https://") || base.startsWith("http://"))
                require(base.toHttpUrl().fragment == null)
                val remaining = urls.filterNot { it.equals(base, ignoreCase = true) }
                if (change != PrivateChange.ADD) require(remaining.size < urls.size)
                urls = if (change == PrivateChange.ADD) remaining + base else remaining
                // Removing keeps a hash so a stale server backup cannot republish the source.
                if (preferences.updateVisibility(prefs, base, makePrivate = change != PrivateChange.RESTORE)) {
                    publicChange = base
                }
            }
            if (setup || change != null) {
                prefs[vault] = cipher.encrypt(owner, Json.encodeToString(PrivateSources(pin, urls)))
            }
            result = urls
        }
        publicChange?.let(onPublicChange)
        result ?: throw WrongPrivatePin()
    }
}
