package com.nuvio.tv.data.simkl

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class SimklAuthRepositoryTest {
    private val deviceConfig = SimklApiConfiguration("legacy", "nuvio", "1", v2ClientId = "public-v2")
    private val challenge = """{"device_code":"private+code","user_code":"ABCD-1234","verification_uri":"https://simkl.com/pin","verification_uri_complete":"https://simkl.com/pin?user_code=ABCD-1234","expires_in":900,"interval":5}"""
    private fun deviceTokens(token: String, scope: String = "media:write") =
        """{"token_type":"Bearer","access_token":"$token","refresh_token":"refresh-fixture","scope":"$scope","expires_in":600}"""

    @Test
    fun `a corrected plan is read again, so a resubscription is picked up`() = runTest {
        val harness = Harness(
            response(200, """{"user":{"name":"viewer"},"account":{"id":42,"type":"vip"}}""")
        )
        harness.storage.completePinAuthorization("secret-token", harness.storage.currentScope())
        harness.storage.saveIdentity("viewer", 42, accountType = "pro")

        assertTrue(harness.repository.markPlanAsFree())
        // A plan that does not prove Pro or VIP is read again, which is where the upgrade arrives.
        assertEquals("vip", harness.repository.ensurePlanLoaded())

        assertEquals("vip", harness.storage.state.value.accountType)
    }

    @Test
    fun `a disconnected account has no plan to correct`() = runTest {
        val harness = Harness()

        assertFalse(harness.repository.markPlanAsFree())

        assertTrue(harness.engine.requests.isEmpty())
    }

    @Test
    fun `a disconnected account reports the stored plan without a request`() = runTest {
        val harness = Harness()

        assertNull(harness.repository.ensurePlanLoaded())
        assertTrue(harness.engine.requests.isEmpty())
    }

    @Test
    fun `a failed plan read keeps the stored plan instead of throwing`() = runTest {
        val harness = Harness(response(400, """{"error":"settings_unavailable"}"""))
        harness.storage.completePinAuthorization("secret-token", harness.storage.currentScope())
        harness.storage.saveIdentity("viewer", 42, accountType = "free")

        assertEquals("free", harness.repository.ensurePlanLoaded())

        assertEquals("free", harness.storage.state.value.accountType)
    }

    @Test
    fun `a plan that does not prove pro is read again so an upgrade is picked up`() = runTest {
        val harness = Harness(
            response(200, """{"user":{"name":"viewer"},"account":{"id":42,"type":"free"}}"""),
            response(200, """{"user":{"name":"viewer"},"account":{"id":42,"type":"vip"}}""")
        )
        harness.storage.completePinAuthorization("secret-token", harness.storage.currentScope())

        assertEquals("free", harness.repository.ensurePlanLoaded())
        assertEquals("vip", harness.repository.ensurePlanLoaded())

        assertEquals(2, harness.engine.requests.size)
    }

    @Test
    fun `a plan that is missing or blank keeps the one already stored`() = runTest {
        val harness = Harness(
            response(200, """{"user":{"name":"viewer"},"account":{"id":42,"type":"vip"}}"""),
            response(200, """{"user":{"name":"viewer"},"account":{"id":42}}"""),
            response(200, """{"user":{"name":"viewer"},"account":{"id":42,"type":"   "}}""")
        )
        harness.storage.completePinAuthorization("secret-token", harness.storage.currentScope())

        harness.repository.refreshUserSettings()
        harness.repository.refreshUserSettings()
        harness.repository.refreshUserSettings()

        assertEquals("vip", harness.storage.state.value.accountType)
    }

    @Test
    fun `a plan without rewatches already is left as it is`() = runTest {
        val harness = Harness()
        harness.storage.completePinAuthorization("secret-token", harness.storage.currentScope())
        harness.storage.saveIdentity("viewer", 42, accountType = "free")

        assertFalse(harness.repository.markPlanAsFree())

        assertEquals("free", harness.storage.state.value.accountType)
        assertTrue(harness.engine.requests.isEmpty())
    }

    @Test
    fun `a stop that says rewatches need a plan corrects the cached one`() = runTest {
        val harness = Harness()
        harness.storage.completePinAuthorization("secret-token", harness.storage.currentScope())
        harness.storage.saveIdentity("viewer", 42, accountType = "pro")

        assertTrue(harness.repository.markPlanAsFree())

        assertEquals("free", harness.storage.state.value.accountType)
        assertFalse(isSimklRewatchPlanEligible(harness.storage.state.value.accountType))
        // Only the plan moves. The identity the app already knows is kept, and nothing is asked of the
        // account: the answer that said the plan no longer covers rewatches is the one being acted on.
        assertEquals("viewer", harness.storage.state.value.username)
        assertEquals(42L, harness.storage.state.value.accountId)
        assertTrue(harness.engine.requests.isEmpty())
    }

    @Test
    fun `an eligible plan is reused without reading the account again`() = runTest {
        val harness = Harness()
        harness.storage.completePinAuthorization("secret-token", harness.storage.currentScope())
        harness.storage.saveIdentity("viewer", 42, accountType = "pro")

        assertEquals("pro", harness.repository.ensurePlanLoaded())
        assertTrue(harness.engine.requests.isEmpty())
    }

    @Test
    fun `an unknown plan is read once and then reused`() = runTest {
        val harness = Harness(
            response(200, """{"user":{"name":"viewer"},"account":{"id":42,"type":"pro"}}""")
        )
        harness.storage.completePinAuthorization("secret-token", harness.storage.currentScope())

        assertEquals("pro", harness.repository.ensurePlanLoaded())

        val request = harness.engine.requests.single()
        assertEquals("POST", request.method)
        assertTrue(request.url.contains("/users/settings"))
        assertEquals("Bearer secret-token", request.headers["Authorization"])

        assertEquals("pro", harness.repository.ensurePlanLoaded())
        assertEquals(1, harness.engine.requests.size)
    }

    @Test
    fun `user settings store the plan the rewatch feature needs`() = runTest {
        val harness = Harness(
            response(200, """{"user":{"name":"viewer"},"account":{"id":42,"type":"pro"}}""")
        )
        harness.storage.completePinAuthorization("secret-token", harness.storage.currentScope())

        assertEquals("viewer", harness.repository.refreshUserSettings())

        assertEquals(42L, harness.storage.state.value.accountId)
        assertEquals("pro", harness.storage.state.value.accountType)
    }

    @Test
    fun `device connects with the granted scopes and refreshes before the next dated write`() = runTest {
        val h = Harness(response(200, challenge), response(400, """{"error":"slow_down"}"""),
            response(400, """{"error":"authorization_pending"}"""), response(200, deviceTokens("first")),
            response(200, "{}"), response(200, deviceTokens("second")), response(201, "{}"), configuration = deviceConfig)
        val session = h.repository.startPinAuth()
        assertEquals("ABCD-1234", session.userCode)
        assertEquals("https://simkl.com/pin?user_code=ABCD-1234", session.verificationUri)
        assertEquals(SimklPinPollResult.Pending, h.repository.pollPin())
        assertEquals(10, h.storage.state.value.pinSession?.intervalSeconds)
        assertEquals(SimklPinPollResult.Pending, h.repository.pollPin())
        assertEquals(SimklPinPollResult.Authorized, h.repository.pollPin())
        val scope = h.repository.replayDateScope()
        assertEquals(h.storage.currentScope(), scope)
        assertTrue(h.engine.requests.none { "private" in it.url || "refresh-fixture" in it.url })
        h.now = 601_000
        h.client.execute(SimklApiRequest(SimklHttpMethod.POST, "/sync/history/edit-dates",
            requiredV2Scope = "media:write"), expectedAuthScope = scope)
        val refresh = h.engine.requests[h.engine.requests.lastIndex - 1]
        assertTrue("grant_type=refresh_token" in refresh.body)
        val write = h.engine.requests.last()
        assertTrue("client_id=public-v2" in write.url)
        assertEquals("Bearer second", write.headers["Authorization"])
    }

    @Test
    fun `read-only device approval cannot create a write grant`() = runTest {
        val h = Harness(response(200, challenge), response(200, deviceTokens("fixture", "media:read")), configuration = deviceConfig)
        h.repository.startPinAuth()
        val error = runCatching { h.repository.pollPin() }.exceptionOrNull()
        assertTrue(error is SimklAuthException)
        assertNull(h.repository.replayDateScope())
        assertFalse(h.storage.state.value.isAuthenticated)
    }

    @Test
    fun `cancelled or switched profile does not receive an in-flight device grant`() = runTest {
        for (switch in listOf(false, true)) {
            val h = Harness(response(200, challenge), response(200, deviceTokens("fixture")), configuration = deviceConfig)
            h.repository.startPinAuth()
            h.engine.beforeResponse = { if (switch) h.storage.switchProfile(2) else h.repository.cancelPinAuth() }
            assertEquals(SimklPinPollResult.Invalidated, h.repository.pollPin())
            assertNull(h.storage.authorization())
        }
    }

    @Test
    fun `reconnecting keeps the old account and cache unless the V2 account ID matches`() = runTest {
        for (id in listOf(42, 81)) {
            val h = Harness(response(200, challenge), response(200, deviceTokens("new-grant")),
                response(200, """{"account":{"id":$id}}"""), response(200, """{"account":{"id":42}}"""), configuration = deviceConfig)
            val scope = h.storage.currentScope()
            h.storage.completePinAuthorization("legacy-grant", scope)
            h.storage.saveIdentity("viewer", 42, scope = scope)
            assertTrue(h.repository.canReconnectForReplayDates())
            h.repository.startPinAuth()
            assertEquals(SimklConnectionMode.AWAITING_APPROVAL, h.storage.state.value.mode)
            assertEquals("legacy-grant", h.storage.accessToken())
            val result = runCatching { h.repository.pollPin() }
            if (id == 42) {
                assertEquals(SimklPinPollResult.Authorized, result.getOrThrow())
                assertEquals("new-grant", h.storage.accessToken())
            } else {
                assertEquals(SimklAuthError.DIFFERENT_ACCOUNT, (result.exceptionOrNull() as SimklAuthException).error)
                assertEquals("legacy-grant", h.storage.accessToken())
                assertEquals("viewer", h.storage.state.value.username)
            }
            assertEquals(SimklConnectionMode.CONNECTED, h.storage.state.value.mode)
            assertEquals(scope, h.storage.currentScope())
        }
    }

    @Test
    fun `existing PIN token remains usable when the application gains a V2 client ID`() = runTest {
        val h = Harness(response(200, "{}"), configuration = deviceConfig)
        h.storage.completePinAuthorization("legacy-fixture", h.storage.currentScope())
        h.repository.refreshUserSettings()
        assertNull(h.repository.replayDateScope())
        assertTrue("client_id=legacy" in h.engine.requests.single().url)
        assertEquals("Bearer legacy-fixture", h.engine.requests.single().headers["Authorization"])
    }

    @Test
    fun `pin creation persists documented session fields`() = runTest {
        val harness = Harness(
            response(
                200,
                """{"device_code":"DEVICE_CODE","user_code":"A1B2C","verification_uri":"https://simkl.com/pin","expires_in":900,"interval":5}"""
            )
        )

        val session = harness.repository.startPinAuth()

        assertEquals("A1B2C", session.userCode)
        assertEquals("https://simkl.com/pin", session.verificationUri)
        assertEquals(900_000L, session.expiresAtEpochMs)
        assertEquals(5, session.intervalSeconds)
        assertEquals(SimklConnectionMode.AWAITING_APPROVAL, harness.storage.state.value.mode)
        assertFalse("Authorization" in harness.engine.requests.single().headers)
    }

    @Test
    fun `pending poll keeps the original pin session`() = runTest {
        val harness = Harness(response(400, """{"error":"authorization_pending"}"""))
        harness.storage.saveDeviceChallenge(session().copy(usesDeviceGrant = true), "private-code", harness.storage.currentScope())

        assertEquals(SimklPinPollResult.Pending, harness.repository.pollPin())
        assertEquals("ABCDE", harness.storage.state.value.pinSession?.userCode)
        assertFalse(harness.storage.state.value.isAuthenticated)
    }

    @Test
    fun `approved pin stores token clears code and loads identity`() = runTest {
        val harness = Harness(
            response(200, deviceTokens("secret-token")),
            response(200, """{"user":{"name":"viewer"},"account":{"id":42}}""")
        )
        harness.storage.saveDeviceChallenge(session().copy(usesDeviceGrant = true), "private-code", harness.storage.currentScope())

        assertEquals(SimklPinPollResult.Authorized, harness.repository.pollPin())

        assertEquals("secret-token", harness.storage.accessToken())
        assertNull(harness.storage.state.value.pinSession)
        assertTrue(harness.storage.state.value.isAuthenticated)
        assertEquals("viewer", harness.storage.state.value.username)
        assertEquals(42L, harness.storage.state.value.accountId)
        assertEquals("Bearer secret-token", harness.engine.requests.last().headers["Authorization"])
    }

    @Test
    fun `approved pin remains connected when identity fetch fails`() = runTest {
        val harness = Harness(
            response(200, deviceTokens("secret-token")),
            response(400, """{"error":"settings_unavailable"}""")
        )
        harness.storage.saveDeviceChallenge(session().copy(usesDeviceGrant = true), "private-code", harness.storage.currentScope())

        assertEquals(SimklPinPollResult.Authorized, harness.repository.pollPin())
        assertTrue(harness.storage.state.value.isAuthenticated)
        assertEquals("secret-token", harness.storage.accessToken())
        assertNull(harness.storage.state.value.username)
    }

    @Test
    fun `connected account can recover a missing normalized identity`() = runTest {
        val harness = Harness(
            response(200, """{"user":{"name":"  Actual Viewer  "},"account":{"id":42}}""")
        )
        harness.storage.completePinAuthorization("secret-token", harness.storage.currentScope())

        assertEquals("Actual Viewer", harness.repository.refreshUserSettings())
        assertEquals("Actual Viewer", harness.storage.state.value.username)
        assertEquals(42L, harness.storage.state.value.accountId)
        assertTrue(harness.storage.state.value.hasFetchedUserSettings)
    }

    @Test
    fun `a pending V1 code from an older installation cannot create a new V1 grant`() = runTest {
        val harness = Harness()
        harness.storage.savePinSession(session())

        assertEquals(SimklPinPollResult.Invalidated, harness.repository.pollPin())
        assertTrue(harness.engine.requests.isEmpty())
        assertNull(harness.storage.state.value.pinSession)
        assertEquals(SimklAuthError.PIN_INVALIDATED, harness.storage.state.value.error)
    }

    @Test
    fun `expired pin stops without a network request`() = runTest {
        val harness = Harness()
        harness.now = 20_000L
        harness.storage.savePinSession(session(expiresAt = 10_000L))

        assertEquals(SimklPinPollResult.Expired, harness.repository.pollPin())
        assertTrue(harness.engine.requests.isEmpty())
        assertEquals(SimklAuthError.PIN_EXPIRED, harness.storage.state.value.error)
    }

    @Test
    fun `a legacy registration alone cannot start a new login`() {
        val harness = Harness(configuration = SimklApiConfiguration("legacy-only", "nuvio", "1.0"))

        val error = assertThrows(SimklAuthException::class.java) {
            kotlinx.coroutines.runBlocking { harness.repository.startPinAuth() }
        }

        assertEquals(SimklAuthError.MISSING_CLIENT_ID, error.error)
        assertTrue(harness.engine.requests.isEmpty())
    }

    @Test
    fun `disconnect removes identity pin and access token`() {
        val harness = Harness()
        harness.storage.completePinAuthorization("token", harness.storage.currentScope())
        harness.storage.saveIdentity("viewer", 42)
        harness.storage.savePinSession(session())

        harness.repository.disconnect()

        assertNull(harness.storage.accessToken())
        assertEquals(SimklAuthState(), harness.storage.state.value)
    }

    @Test
    fun `approved pin is discarded when the active profile changes during polling`() = runTest {
        val harness = Harness(response(200, deviceTokens("profile-one-token")))
        harness.storage.saveDeviceChallenge(session().copy(usesDeviceGrant = true), "private-code", harness.storage.currentScope())
        harness.engine.beforeResponse = { harness.storage.switchProfile(2) }

        assertEquals(SimklPinPollResult.Invalidated, harness.repository.pollPin())
        assertNull(harness.storage.accessToken())

        harness.storage.switchProfile(1)

        assertNull(harness.storage.accessToken())
        assertFalse(harness.storage.state.value.isAuthenticated)
    }

    @Test
    fun `delayed unauthorized response cannot disconnect the newly active profile`() {
        val harness = Harness(response(401))
        harness.storage.completePinAuthorization("profile-one-token", harness.storage.currentScope())
        harness.storage.switchProfile(2)
        harness.storage.completePinAuthorization("profile-two-token", harness.storage.currentScope())
        harness.storage.switchProfile(1)
        harness.engine.beforeResponse = { harness.storage.switchProfile(2) }

        assertThrows(SimklApiException::class.java) {
            kotlinx.coroutines.runBlocking { harness.repository.refreshUserSettings() }
        }

        assertEquals("profile-two-token", harness.storage.accessToken())
        assertTrue(harness.storage.state.value.isAuthenticated)
        assertNull(harness.storage.state.value.error)
    }

    private class Harness(
        vararg responses: SimklRawHttpResponse,
        configuration: SimklApiConfiguration = SimklApiConfiguration("client-id", "nuvio", "1.0", v2ClientId = "public-v2")
    ) {
        var now = 0L
        val engine = RecordingEngine(*responses)
        val storage = FakeStorage()
        val client = SimklApiClient(
            engine = engine,
            configuration = configuration,
            authorization = storage::authorization,
            deviceStorage = storage,
            onUnauthorized = { authorization ->
                storage.clearAuth(
                    error = SimklAuthError.AUTHORIZATION_REVOKED,
                    scope = authorization.scope,
                    expectedAccessToken = authorization.accessToken
                )
            },
            nowEpochMs = { now },
            sleep = { now += it },
            retryJitterMs = { 0L }
        )
        val repository = SimklAuthRepository(client, configuration, storage) { now }
    }

    private class FakeStorage : SimklAuthStorage {
        private val profiles = mutableMapOf(1 to StoredProfile())
        private val mutableState = MutableStateFlow(SimklAuthState())
        private var activeProfileId = 1
        private var generation = 0L
        override val state: StateFlow<SimklAuthState> = mutableState

        override fun currentScope() = SimklAuthScope(activeProfileId, generation)

        override fun isCurrent(scope: SimklAuthScope): Boolean = scope == currentScope()

        override fun authorization(): SimklAuthorization? {
            val token = currentProfile().token ?: return null
            val grant = currentProfile().deviceGrant
            return SimklAuthorization(currentScope(), token, grant?.clientId, grant?.scopes.orEmpty())
        }

        override fun deviceTokens(scope: SimklAuthScope) = currentProfile().deviceGrant.takeIf { isCurrent(scope) }

        override fun saveDeviceTokens(tokens: SimklDeviceTokens, scope: SimklAuthScope, expectedAccessToken: String?, expectedSession: SimklPinSession?): Boolean {
            if (currentProfile().token != expectedAccessToken || (expectedSession != null && state.value.pinSession != expectedSession)) return false
            return mutate(scope) {
                it.deviceGrant = tokens
                it.token = tokens.accessToken
                if (expectedSession != null) it.privateCode = null
                it.state = it.state.copy(isAuthenticated = true, pinSession = it.state.pinSession.takeIf { expectedSession == null })
            }
        }

        override fun saveDeviceChallenge(session: SimklPinSession, privateCode: String, scope: SimklAuthScope, expectedSession: SimklPinSession?): Boolean {
            if (expectedSession != null && state.value.pinSession != expectedSession) return false
            return mutate(scope) {
                it.privateCode = privateCode
                it.state = it.state.copy(pinSession = session)
            }
        }

        override fun deviceCode(session: SimklPinSession, scope: SimklAuthScope) =
            currentProfile().privateCode.takeIf { isCurrent(scope) && state.value.pinSession == session }

        fun savePinSession(session: SimklPinSession, scope: SimklAuthScope = currentScope()): Boolean =
            mutate(scope) { profile ->
                profile.state = profile.state.copy(pinSession = session, error = null)
            }

        override fun clearPinSession(error: SimklAuthError?, scope: SimklAuthScope): Boolean =
            mutate(scope) { profile ->
                profile.state = profile.state.copy(pinSession = null, error = error)
            }

        fun completePinAuthorization(token: String, scope: SimklAuthScope): Boolean =
            mutate(scope) { profile ->
                profile.token = token
                profile.state = profile.state.copy(
                    isAuthenticated = true,
                    pinSession = null,
                    error = null
                )
            }

        override fun saveIdentity(
            username: String?,
            accountId: Long?,
            accountType: String?,
            settingsActivityWatermark: String?,
            scope: SimklAuthScope
        ): Boolean = mutate(scope) { profile ->
            profile.state = profile.state.copy(
                username = username,
                accountId = accountId,
                hasFetchedUserSettings = true,
                accountType = accountType ?: profile.state.accountType,
                settingsActivityWatermark = settingsActivityWatermark
                    ?: profile.state.settingsActivityWatermark
            )
        }

        override fun recordSettingsActivityWatermark(
            watermark: String,
            scope: SimklAuthScope
        ): Boolean = mutate(scope) { profile ->
            profile.state = profile.state.copy(settingsActivityWatermark = watermark)
        }

        override fun clearAuth(
            error: SimklAuthError?,
            scope: SimklAuthScope,
            expectedAccessToken: String?
        ): Boolean {
            if (!isCurrent(scope)) return false
            val profile = currentProfile()
            if (expectedAccessToken != null && profile.token != expectedAccessToken) return false
            profile.token = null
            profile.deviceGrant = null
            profile.privateCode = null
            profile.state = SimklAuthState(error = error)
            generation += 1L
            publish()
            return true
        }

        override fun removeProfile(profileId: Int) {
            profiles.remove(profileId)
            if (profileId == activeProfileId) {
                generation += 1L
                profiles[profileId] = StoredProfile()
                publish()
            }
        }

        override fun clearAllProfiles() {
            profiles.clear()
            generation += 1L
            profiles[activeProfileId] = StoredProfile()
            publish()
        }

        fun switchProfile(profileId: Int) {
            if (profileId != activeProfileId) {
                activeProfileId = profileId
                generation += 1L
            }
            profiles.getOrPut(profileId, ::StoredProfile)
            publish()
        }

        private fun currentProfile(): StoredProfile = profiles.getOrPut(activeProfileId, ::StoredProfile)

        private fun mutate(scope: SimklAuthScope, block: (StoredProfile) -> Unit): Boolean {
            if (!isCurrent(scope)) return false
            block(currentProfile())
            publish()
            return true
        }

        private fun publish() {
            mutableState.value = currentProfile().state
        }

        private data class StoredProfile(
            var token: String? = null,
            var deviceGrant: SimklDeviceTokens? = null,
            var privateCode: String? = null,
            var state: SimklAuthState = SimklAuthState()
        )
    }

    private class RecordingEngine(vararg responses: SimklRawHttpResponse) : SimklHttpEngine {
        private val responses = ArrayDeque(responses.toList())
        val requests = mutableListOf<Request>()
        var beforeResponse: ((Int) -> Unit)? = null

        override suspend fun execute(
            method: String,
            url: String,
            headers: Map<String, String>,
            body: String
        ): SimklRawHttpResponse {
            requests += Request(method, url, headers, body)
            beforeResponse?.invoke(requests.size)
            return responses.removeFirst()
        }
    }

    private data class Request(
        val method: String,
        val url: String,
        val headers: Map<String, String>,
        val body: String
    )

    private fun session(expiresAt: Long = 100_000L) = SimklPinSession(
        userCode = "ABCDE",
        verificationUri = "https://simkl.com/pin",
        expiresAtEpochMs = expiresAt,
        intervalSeconds = 5
    )

    private fun response(status: Int, body: String = "") = SimklRawHttpResponse(status, body)
}
