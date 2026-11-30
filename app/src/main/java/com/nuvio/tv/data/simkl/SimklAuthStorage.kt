package com.nuvio.tv.data.simkl

import kotlinx.coroutines.flow.StateFlow

data class SimklAuthScope(
    val profileId: Int,
    val generation: Long
)

data class SimklAuthorization(
    val scope: SimklAuthScope,
    val accessToken: String,
    /** Only populated by a V2 token grant. Existing PIN connections have neither value. */
    val v2ClientId: String? = null,
    val grantedScopes: Set<String> = emptySet()
)

interface SimklAuthStorage {
    val state: StateFlow<SimklAuthState>

    fun currentScope(): SimklAuthScope
    fun isCurrent(scope: SimklAuthScope): Boolean
    fun authorization(): SimklAuthorization?
    fun deviceTokens(scope: SimklAuthScope): SimklDeviceTokens?
    fun saveDeviceTokens(tokens: SimklDeviceTokens, scope: SimklAuthScope, expectedAccessToken: String?, expectedSession: SimklPinSession? = null): Boolean
    fun saveDeviceChallenge(session: SimklPinSession, privateCode: String, scope: SimklAuthScope, expectedSession: SimklPinSession? = null): Boolean
    fun deviceCode(session: SimklPinSession, scope: SimklAuthScope): String?
    fun accessToken(): String? = authorization()?.accessToken
    fun savePinSession(session: SimklPinSession, scope: SimklAuthScope = currentScope()): Boolean
    fun clearPinSession(
        error: SimklAuthError? = null,
        scope: SimklAuthScope = currentScope()
    ): Boolean
    fun completePinAuthorization(token: String, scope: SimklAuthScope): Boolean
    fun saveIdentity(
        username: String?,
        accountId: Long?,
        accountType: String? = null,
        settingsActivityWatermark: String? = null,
        scope: SimklAuthScope = currentScope()
    ): Boolean
    fun recordSettingsActivityWatermark(
        watermark: String,
        scope: SimklAuthScope = currentScope()
    ): Boolean
    fun clearAuth(
        error: SimklAuthError? = null,
        scope: SimklAuthScope = currentScope(),
        expectedAccessToken: String? = null
    ): Boolean
    fun removeProfile(profileId: Int)
    fun clearAllProfiles()
}
