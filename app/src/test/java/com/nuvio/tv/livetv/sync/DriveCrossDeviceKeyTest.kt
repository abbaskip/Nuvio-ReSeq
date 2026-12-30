package com.nuvio.tv.livetv.sync

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import com.nuvio.tv.core.profile.ProtectedProfilePreferences
import com.nuvio.tv.core.profile.ProfileCipher
import com.nuvio.tv.core.usenet.UsenetConfiguration
import com.nuvio.tv.core.usenet.UsenetIndexer
import com.nuvio.tv.core.usenet.UsenetProvider
import com.nuvio.tv.core.usenet.UsenetSettings
import com.nuvio.tv.core.usenet.UsenetSort
import com.nuvio.tv.core.usenet.UsenetSourceConfiguration
import com.nuvio.tv.core.usenet.UsenetSourceSettings
import com.nuvio.tv.core.player.DirectUsenetAutoPlay
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.data.local.DebridSettingsDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.withTimeout
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import com.nuvio.tv.livetv.sports.SportsGeminiCredentials
import com.nuvio.tv.livetv.tvheadend.TvheadendServerStore
import kotlinx.coroutines.cancel
import com.nuvio.tv.data.local.HomeRowPlacement
import com.nuvio.tv.data.local.PrivateHomeBackup
import com.nuvio.tv.data.local.ProfileDataStore
import com.nuvio.tv.data.local.privateHashes
import com.nuvio.tv.data.tvdb.TvdbCredentialStore
import com.nuvio.tv.domain.model.UserProfile
import com.nuvio.tv.domain.model.DebridStreamAudioTag
import com.nuvio.tv.domain.model.DebridStreamLanguage
import com.nuvio.tv.domain.model.DebridStreamPreferences
import com.nuvio.tv.domain.model.DebridStreamResolution
import com.nuvio.tv.domain.model.DebridStreamSortCriterion
import com.nuvio.tv.domain.model.DebridStreamSortDirection
import com.nuvio.tv.domain.model.DebridStreamSortKey
import com.nuvio.tv.launcher.LauncherRowPlacement
import com.nuvio.tv.launcher.migrateLauncherRows
import com.nuvio.tv.launcher.portableLauncherRows
import com.nuvio.tv.launcher.recommendationPlacementKey
import com.nuvio.tv.launcher.restoreLauncherRows
import io.mockk.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28], application = Application::class)
@org.robolectric.annotation.ConscryptMode(org.robolectric.annotation.ConscryptMode.Mode.OFF)
class DriveCrossDeviceKeyTest {
    /** In-memory Drive endpoint. All requests terminate here, including unexpected requests. */
    private class Drive(
        val name: String = "Nuvio ReSeq TVDB credentials.json",
        val fileId: String = "fixture-file",
        val credentials: Drive? = null
    ) : Interceptor {
        var document: JSONObject? = null
        @Volatile var revision = 0
        var requests = 0
        private fun RequestBody.json() = JSONObject(Buffer().also { writeTo(it) }.readUtf8())

        override fun intercept(chain: Interceptor.Chain): Response {
            val req = chain.request()
            requests++
            check(req.header("Authorization") == "Bearer fixture")
            val query = req.url
            if (credentials != null && (
                query.queryParameter("q")?.contains(credentials.name) == true ||
                query.pathSegments.last() == credentials.fileId ||
                (req.body as? MultipartBody)?.parts?.first()?.body?.json()?.optString("name") == credentials.name
            )) return credentials.intercept(chain)
            val result = when {
                query.encodedPath == "/drive/v3/files" -> {
                    val matches = query.queryParameter("q") == "name='$name' and trashed=false"
                    check(matches || name == "Nuvio ReSeq backup.json")
                    check(query.queryParameter("spaces") == "drive")
                    JSONObject().put("files", JSONArray().apply { if (matches && document != null) put(JSONObject().put("id", fileId)) })
                }
                req.method == "POST" && query.encodedPath == "/upload/drive/v3/files" -> {
                    check(document == null)
                    val body = req.body as MultipartBody
                    check(body.parts[0].body.json().getString("name") == name)
                    document = body.parts[1].body.json()
                    revision++
                    JSONObject().put("id", fileId)
                }
                req.method == "PUT" && query.encodedPath == "/upload/drive/v2/files/$fileId" -> {
                    check(req.header("If-Match") == "\"v$revision\"")
                    document = requireNotNull(req.body).json()
                    revision++
                    JSONObject()
                }
                query.encodedPath == "/drive/v2/files/$fileId" && query.queryParameter("alt") == "media" -> requireNotNull(document)
                query.encodedPath == "/drive/v2/files/$fileId" -> JSONObject().put("id", fileId).put("etag", "\"v$revision\"")
                else -> error("Unexpected Drive request")
            }
            return Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .header("ETag", "\"media$revision\"").body(result.toString().toResponseBody("application/json".toMediaType())).build()
        }
    }

    private class Device(namespace: String, server: Drive, profileName: String = "Primary", realPlayer: Boolean = false) {
        var key: String? = null
        var home = DriveHomeProfile(profileName)
        private var homeBase: String? = null
        private val revision = MutableStateFlow(0L)
        private val ctx = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir() = java.io.File(baseContext.filesDir, namespace).apply { mkdirs() }
            override fun getSharedPreferences(name: String, mode: Int) = baseContext.getSharedPreferences("$namespace.$name", mode)
        }
        private val keys = mockk<TvdbCredentialStore> {
            every { changes } returns revision
            every { read(1) } answers { key }
            every { explicitlyRemoved(1) } returns false
            every { replaceIfUnchanged(1, any(), any()) } answers {
                if (key == secondArg<String?>()) { key = thirdArg(); revision.value++ }
            }
        }
        private val profiles = mockk<ProfileDataStore> {
            every { profilesList } returns flowOf(listOf(UserProfile(1, profileName, "#ffffff")))
        }
        private val homeSettings = mockk<DriveHomeSettings>().also { settings ->
            coEvery { settings.capture(any()) } coAnswers { home }
            coEvery { settings.restore(any(), any(), any()) } coAnswers {
                check(home == secondArg<DriveHomeProfile>())
                home = thirdArg()
            }
        }
        val sourceRevision = MutableStateFlow(0)
        var sources = UsenetSourceConfiguration()
            set(value) {
                field = value
                sourceRevision.value++
            }
        val playback = MutableStateFlow(UsenetConfiguration())
        var aiSettings = emptyMap<String, String>()
        var serverSettings: com.nuvio.tv.livetv.tvheadend.TvheadendServer? = null
        private val sourceSettings = mockk<UsenetSourceSettings> {
            every { read(1) } answers { sources }
            every { update(any(), 1) } answers { sources = firstArg() }
            every { changes } returns sourceRevision
        }
        private val tuning = mockk<UsenetSettings> {
            every { settings } returns playback
            every { validate(any()) } just Runs
            every { update(any()) } answers { playback.value = firstArg() }
        }
        val player = if (realPlayer) PlayerSettingsDataStore(ProfileDataStoreFactory(ctx), mockk {
            every { activeProfileId } returns MutableStateFlow(1)
        }, ctx) else mockk<PlayerSettingsDataStore> {
            coEvery { exportUsenetAutoplay(1) } returns emptyMap()
            every { autoplayChanges(1) } returns flowOf(Unit)
        }
        private val ai = mockk<SportsGeminiCredentials> {
            every { changes } returns MutableStateFlow(0L)
            every { backupSettings(1) } answers { aiSettings }
            every { restoreSettings(1, any(), any()) } answers { aiSettings = thirdArg() }
        }
        private val tvheadend = mockk<TvheadendServerStore> {
            every { revision } returns MutableStateFlow(0)
            every { read(1) } answers { serverSettings }
            every { save(1, any()) } answers { serverSettings = secondArg() }
        }
        val debrid = DebridSettingsDataStore(ProfileDataStoreFactory(ctx), mockk {
            every { activeProfileId } returns MutableStateFlow(1)
        })
        val settings = DriveSetupSettings(sourceSettings, tuning, player, tvheadend, ai, debrid)
        val addons = com.nuvio.tv.data.local.AddonPreferences(ProfileDataStoreFactory(ctx), mockk {
            every { activeProfileId } returns MutableStateFlow(1)
            every { activeProfile } returns UserProfile(1, profileName, "#ffffff")
            every { profiles } returns MutableStateFlow(listOf(UserProfile(1, profileName, "#ffffff")))
        })
        val sync: LiveTvDriveSync
        init {
            ctx.getSharedPreferences("livetv_drive_sync", Context.MODE_PRIVATE).edit().putString("mode", "file").putString("device_id", namespace).commit()
            every { homeSettings.changes(any()) } returns flowOf(Unit)
            sync = LiveTvDriveSync(ctx, mockk(relaxUnitFun = true) {
                every { changes } returns flowOf(Unit)
                every { syncHasSources(any()) } returns false
                coEvery { exportForSync() } coAnswers { JSONObject() }
                coEvery { removedSourceIds() } returns emptySet()
                coEvery { importFromSync(any()) } coAnswers {
                    check(firstArg<JSONObject>().length() == 0)
                    emptySet()
                }
            }, mockk(), keys, mockk(relaxUnitFun = true) {
                coEvery { exportSelections(any()) } returns emptyMap()
                every { selectionChanges(any()) } returns flowOf(Unit)
            }, profiles, mockk(relaxUnitFun = true) {
                coEvery { exportSelections(1) } returns emptyMap()
                every { selectionChanges(1) } returns flowOf(Unit)
            }, mockk(relaxUnitFun = true) {
                coEvery { export(1) } returns emptyMap()
                every { observe(1) } returns flowOf(emptyList())
            }, addons, mockk {
                every { observe(1) } returns debrid.providerKeysForProfile(1)
                coEvery { restore(1, any(), any(), any()) } coAnswers {
                    debrid.setProviderApiKey(secondArg(), arg(3), 1, thirdArg())
                }
            }, settings, homeSettings)
            val cipher = mockk<ProfileCipher> {
                every { encrypt(1, any()) } answers { secondArg<String>().reversed() }
                every { decrypt(1, any()) } answers { secondArg<String>().reversed() }
            }
            LiveTvDriveSync::class.java.getDeclaredField("baseCipher").apply { isAccessible = true }.set(sync, cipher)
            val grantStore = mockk<ProtectedProfilePreferences>(relaxUnitFun = true) {
                every { read(1) } returns "fixture-grant"
                every { read(2) } answers { homeBase }
                every { write(2, any()) } answers { homeBase = secondArg() }
            }
            LiveTvDriveSync::class.java.getDeclaredField("protected").apply { isAccessible = true }.set(sync, grantStore)
            // Keep the release URL and request builder intact while replacing transport in this test instance.
            LiveTvDriveSync::class.java.getDeclaredField("http").apply { isAccessible = true }
                .set(sync, OkHttpClient.Builder().addInterceptor(server).build())
        }
        suspend fun backup() = sync.syncTvdbKeys("fixture", upload = true, restore = false, force = true)
        suspend fun restore() = sync.syncTvdbKeys("fixture", upload = false, restore = true, force = true)
        suspend fun syncHome(upload: Boolean, force: Boolean = false) = sync.syncHomeSettings("fixture", upload, force)
        suspend fun connect() {
            sync.saveGrant(JSONObject().put("scope", "https://www.googleapis.com/auth/drive.file")
                .put("refresh_token", "fixture-grant").put("access_token", "fixture"), "file")
        }
        suspend fun signIn() = sync.finishSignIn(JSONObject().put("scope", "https://www.googleapis.com/auth/drive.file")
            .put("refresh_token", "fixture-grant").put("access_token", "fixture"), "file")
        fun stop() {
            val field = LiveTvDriveSync::class.java.getDeclaredField("scope").apply { isAccessible = true }
            (field.get(sync) as kotlinx.coroutines.CoroutineScope).cancel()
        }
        fun autoSyncOnDisk() = ctx.getSharedPreferences("livetv_drive_sync", Context.MODE_PRIVATE).getBoolean("auto_sync", true)
    }

    @Test fun deviceOrderSurvivesUpdateWithoutSetupSyncOrInstalledManifests() = runBlocking {
        val phoneFile = Drive("Nuvio ReSeq source order order-phone.json", "phone-file")
        val tvFile = Drive("Nuvio ReSeq source order order-tv.json", "tv-file", phoneFile)
        val tv = Device("order-tv", tvFile)
        val phone = Device("order-phone", tvFile)
        val first = "https://addon.test/first?key=private"
        val second = "https://addon.test/second"
        val playlist = "iptv-playlist:main"
        val order = listOf(first, second, com.nuvio.tv.core.usenet.BuiltInUsenetService.SOURCE_KEY, playlist)
        try {
            tv.connect()
            assertFalse(tv.autoSyncOnDisk())
            tv.addons.setStreamSourceOrder(order)
            tv.sync.startSourceOrderSync()
            withTimeout(10_000) { tv.addons.deviceOrders(1).first { !it.pending } }
            assertEquals(1, tvFile.revision)
            assertFalse(tvFile.document.toString().contains("private"))
            assertFalse(tvFile.document.toString().contains("https://"))
            assertFalse(tvFile.document.toString().contains("Primary"))
            phone.addons.setStreamSourceOrder(order.reversed())
            phone.sync.syncDeviceOrders("fixture")
            assertEquals(1, phoneFile.revision)
            assertEquals(1, tvFile.revision)
            tv.addons.importStreamSourceSelections(1, emptyMap())
            tv.addons.setPlaylistStreamEnabled(playlist, false)
            withTimeout(10_000) { tv.addons.deviceOrders(1).first { it.keys != null } }
            assertEquals(setOf(playlist), tv.addons.mixedStreamSources.first().second)
            assertFalse(first in tv.addons.installedAddonUrls.first())
            tv.addons.setAddonOrder(listOf(second, first), fromAccountSync = true)
            assertEquals(listOf(first, second), tv.addons.installedAddonUrls.first())
            assertEquals(order.map { com.nuvio.tv.core.streams.streamSourceKey(it) }, tv.addons.mixedStreamSources.first().first)
            tv.addons.setStreamSourceOrder(order.reversed())
            withTimeout(10_000) { tv.addons.deviceOrders(1).first { !it.pending } }
            assertEquals(2, tvFile.revision)
            assertEquals(1, phoneFile.revision)
            assertFalse(tv.addons.deviceOrders(1).first().pending)
        } finally {
            tv.stop()
            phone.stop()
        }
    }

    @Test fun wrongDeviceFileLeavesOfflineMovePendingUntilSafeRetry() = runBlocking {
        val drive = Drive("Nuvio ReSeq source order retry.json")
        val tv = Device("retry", drive)
        try {
            val playlist = "iptv-playlist:test"
            val addon = "https://addons.test/one"
            tv.addons.setStreamSourceOrder(listOf(addon, playlist))
            tv.sync.syncDeviceOrders("fixture")
            tv.addons.setStreamSourceOrder(listOf(playlist, addon))
            val pending = tv.addons.deviceOrders(1).first()
            assertTrue(pending.pending)
            drive.document!!.put("deviceId", "different")
            assertTrue(runCatching { tv.sync.syncDeviceOrders("fixture") }.isFailure)
            assertEquals(pending, tv.addons.deviceOrders(1).first())
            assertEquals(1, drive.revision)
            drive.document!!.put("deviceId", "retry")
            tv.sync.syncDeviceOrders("fixture")
            assertEquals(pending.copy(pending = false), tv.addons.deviceOrders(1).first())
            assertEquals(2, drive.revision)
        } finally {
            tv.stop()
        }
    }

    @Test fun debridSettingsAndKeysTravelTogetherInSeparateFiles() = runBlocking {
        val keys = Drive("Nuvio ReSeq provider credentials.json", "credential-file")
        val drive = Drive("Nuvio ReSeq backup.json", credentials = keys)
        val tv = Device("debrid-source", drive)
        val phone = Device("debrid-receiver", drive)
        try {
            tv.debrid.setTorboxApiKey("fixture-tb-key")
            tv.debrid.setPremiumizeApiKey("fixture-pm-key")
            tv.debrid.setResolverPriority(listOf("premiumize", "torbox"))
            tv.debrid.setEnabled(true)
            tv.debrid.setCloudLibraryEnabled(false)
            tv.debrid.setInstantPlaybackPreparationLimit(4)
            tv.debrid.setFormatServerResults(true)
            tv.debrid.setStreamTemplates("[{service.shortName}] ⚡\n{stream.resolution}", "")
            tv.debrid.setStreamPreferences(DebridStreamPreferences(
                maxResults = 24, maxPerQuality = 3, sizeMinGb = 2, sizeMaxGb = 90,
                requiredResolutions = listOf(DebridStreamResolution.P2160),
                preferredLanguages = listOf(DebridStreamLanguage.EN, DebridStreamLanguage.FR),
                excludedAudioTags = listOf(DebridStreamAudioTag.DTS),
                requiredReleaseGroups = listOf("Example"),
                sortCriteria = listOf(DebridStreamSortCriterion(DebridStreamSortKey.SIZE, DebridStreamSortDirection.ASC))
            ))
            tv.signIn()
            assertTrue(tv.sync.state.value.message, tv.autoSyncOnDisk())
            assertFalse(drive.document.toString().contains("fixture-tb-key"))
            assertFalse(drive.document.toString().contains("fixture-pm-key"))
            assertTrue(keys.document.toString().contains("fixture-tb-key"))
            assertTrue(keys.document.toString().contains("fixture-pm-key"))
            assertFalse(keys.document.toString().contains("resolver_priority"))
            phone.signIn()
            assertTrue(phone.sync.state.value.message, phone.autoSyncOnDisk())
            assertEquals(tv.debrid.settings.first(), phone.debrid.settings.first())
            assertEquals("premiumize", phone.debrid.settings.first().activeResolverProviderId)
            assertEquals(1, drive.revision)

            tv.debrid.setEnabled(false)
            tv.debrid.setResolverPriority(listOf("torbox"))
            tv.debrid.setStreamTemplates("", "🎬 {stream.originalDescription}")
            tv.debrid.setStreamPreferences(DebridStreamPreferences())
            tv.sync.backUpNow()
            withTimeout(10_000) { tv.sync.state.first { !it.busy && it.message == "Backed up to Google Drive." } }
            phone.sync.restoreNow()
            val restored = kotlinx.coroutines.withTimeoutOrNull(10_000) { phone.sync.state.first { !it.busy && it.message == "Restored from Google Drive." } }
            assertNotNull(phone.sync.state.value.message, restored)
            assertEquals(tv.debrid.settings.first(), phone.debrid.settings.first())
            assertEquals(1, keys.revision)
        } finally {
            tv.stop()
            phone.stop()
        }
    }

    @Test fun signInRestoresStandardSetupWithoutPlaylistsOrPassphrase() = runBlocking {
        val drive = Drive("Nuvio ReSeq backup.json")
        val tv = Device("configured", drive)
        val phone = Device("fresh", drive)
        val other = Device("other", drive, "Someone else")
        try {
            tv.sources = UsenetSourceConfiguration(enabled = true, firstUseAccepted = true, nzbIndexEnabled = true,
                providers = listOf(UsenetProvider(name = "News", host = "news.example.org", username = "user", password = "fixture-password")),
                indexers = listOf(UsenetIndexer(name = "Index", apiUrl = "https://index.example.org",
                    apiKey = "fixture-key", movieCategories = "2000,2010", timeoutSeconds = 30)),
                sort = UsenetSort.NEWEST, maxAgeDays = 60)
            tv.playback.value = UsenetConfiguration(searchUserAgent = "Test/1", maxConnections = 40, prefetchResults = true)
            tv.signIn()
            assertTrue(tv.sync.state.value.message, tv.autoSyncOnDisk())
            assertEquals(tv.sync.state.value.message, 1, drive.revision)
            phone.signIn()
            assertTrue(phone.sync.state.value.message, phone.autoSyncOnDisk())
            assertEquals(tv.sources, phone.sources)
            assertEquals(tv.playback.value, phone.playback.value)
            assertEquals(1, drive.revision)

            other.signIn()
            assertFalse(other.autoSyncOnDisk())
            assertEquals(UsenetSourceConfiguration(), other.sources)
            assertEquals(1, drive.revision)
        } finally {
            tv.stop()
            phone.stop()
            other.stop()
        }
    }

    @Test fun standardBackupAndRestoreCarryAutoplayAndLaterCredentialEdits() = runBlocking {
        val drive = Drive("Nuvio ReSeq backup.json")
        val tv = Device("edit-source", drive, realPlayer = true)
        val phone = Device("edit-target", drive, realPlayer = true)
        try {
            tv.player.setDirectUsenetAutoPlay(DirectUsenetAutoPlay(immediate = true, approved = true,
                fallback = true, immediateOrder = listOf("News", "Others")))
            tv.player.setStreamAutoPlayFallbackPlaylistsEnabled(false)
            tv.player.setStreamAutoPlayFallbackMaxSources(4)
            tv.player.setStreamAutoPlayImmediatePlaylistsEnabled(true)
            tv.player.setStreamAutoPlayFallbackOnFailure(true)
            tv.sources = UsenetSourceConfiguration(providers = listOf(UsenetProvider(
                name = "News", host = "news.example.org", username = "user", password = "old")))
            tv.signIn()
            phone.signIn()
            assertEquals(tv.player.exportUsenetAutoplay(1), phone.player.exportUsenetAutoplay(1))
            assertEquals(5, phone.player.exportUsenetAutoplay(1).size)
            tv.sources = tv.sources.copy(providers = listOf(tv.sources.providers.single().copy(password = "new")))
            tv.sync.backUpNow()
            withTimeout(5_000) { tv.sync.state.first { !it.busy && it.message == "Backed up to Google Drive." } }
            phone.sync.restoreNow()
            withTimeout(5_000) { phone.sync.state.first { !it.busy && it.message == "Restored from Google Drive." } }
            assertEquals("new", phone.sources.providers.single().password)
            assertEquals(2, drive.revision)
        } finally {
            tv.stop()
            phone.stop()
        }
    }

    @Test fun sourceEditsTriggerTheOrdinaryChangeObserver() = runBlocking {
        val device = Device("observer", Drive())
        withTimeout(5_000) {
            val events = device.settings.changes(listOf(UserProfile(1, "Primary", "#ffffff")))
                .produceIn(this)
            try {
                // Source, playback, Tvheadend, AI, autoplay and debrid each publish their initial value.
                repeat(6) { events.receive() }
                device.sources = UsenetSourceConfiguration(maxAgeDays = 100)
                events.receive()
                device.debrid.setResolverPriority(listOf("premiumize", "torbox"))
                events.receive()
            } finally {
                events.cancel()
            }
        }
    }

    @Test fun settingsPreserveOlderBackupsAndValidateBeforeApplying() = runBlocking {
        val device = Device("legacy", Drive())
        val profiles = listOf(UserProfile(1, "Primary", "#ffffff"))
        device.sources = UsenetSourceConfiguration(maxAgeDays = 123)
        device.aiSettings = mapOf("openai" to "fixture", "provider" to "openai")
        device.serverSettings = com.nuvio.tv.livetv.tvheadend.TvheadendServer.decode(
            """{"address":"http://local.test:9981/","username":"user","password":"secret"}""")
        val data = JSONObject().put("reseq_profile:1", JSONObject().put("t", "str").put("v", "Primary"))
        device.debrid.setResolverPriority(listOf("premiumize", "torbox"))
        device.settings.prepare(data, profiles).invoke()
        assertEquals(123, device.sources.maxAgeDays)
        assertEquals(listOf("premiumize", "torbox"), device.debrid.settings.first().resolverPriority)
        device.settings.capture(data, profiles, null)
        val target = Device("receiving", Drive())
        val invalid = JSONObject(data.toString()).put("reseq_setup:1:debrid:torbox_api_key",
            JSONObject().put("t", "str").put("v", "\"secret\""))
        assertTrue(runCatching { target.settings.prepare(invalid, profiles).invoke() }.isFailure)
        assertEquals(UsenetSourceConfiguration(), target.sources)
        assertTrue(target.debrid.exportDriveSettings(1).isEmpty())
        assertTrue(target.debrid.providerKeysForProfile(1).first().isEmpty())
        target.settings.prepare(data, profiles).invoke()
        assertEquals(device.debrid.settings.first(), target.debrid.settings.first())
        assertEquals(device.aiSettings, target.aiSettings)
        assertEquals("secret", target.serverSettings?.password)

        val cleared = JSONObject(data.toString())
        cleared.remove("reseq_setup:1:usenet")
        device.sources = UsenetSourceConfiguration()
        device.settings.capture(cleared, profiles, data)
        target.settings.prepare(cleared, profiles).invoke()
        assertEquals(UsenetSourceConfiguration(), target.sources)

        data.getJSONObject("reseq_setup:1:usenet").put("v", """{"maxAgeDays":-1,"password":"secret"}""")
        data.put("reseq_setup:playback", JSONObject().put("t", "str").put("v", """{"maxConnections":99}"""))
        val error = runCatching { target.settings.prepare(data, profiles).invoke() }.exceptionOrNull()
        assertNotNull(error)
        assertFalse(error!!.message.orEmpty().contains("secret"))
        assertEquals(UsenetConfiguration(), target.playback.value)
    }

    @Test fun homeAndStashRestoreAndSyncBetweenInstancesWithoutAStandardBackup() = runBlocking {
        val server = Drive("Nuvio ReSeq Home and Stash.json")
        val tv = Device("home-tv", server)
        val phone = Device("home-phone", server)
        val url = "https://private.example.test/config?key=fixture"
        tv.home = DriveHomeProfile(
            name = "Primary",
            rows = HomeRowPlacement(listOf("collection_one", "server_fixture_movie_films", "reseq.tv.mix_movie_mix")),
            launcherRows = listOf(LauncherRowPlacement("apps", -2), LauncherRowPlacement("next.example.test", 3)),
            privateHome = PrivateHomeBackup("4321", listOf(url), privateHashes(url).sorted()),
            stash = Json.decodeFromString<JsonObject>(
                """{"address":"http://stash.local:9999/","username":"fixture","password":"fixture-password"}"""
            )
        )
        assertTrue(tv.syncHome(upload = true, force = true))
        assertTrue(phone.syncHome(upload = false, force = true))
        assertEquals(tv.home, phone.home)

        tv.home = tv.home.copy(stash = null)
        phone.home = phone.home.copy(rows = phone.home.rows!!.copy(order = phone.home.rows!!.order.reversed()))
        assertTrue(tv.syncHome(upload = true))
        assertTrue(phone.syncHome(upload = true))
        assertTrue(tv.syncHome(upload = false))
        assertEquals(phone.home, tv.home)
        assertNull(phone.home.stash)

        val different = Device("home-other", server, "Different profile")
        assertTrue(runCatching { different.syncHome(upload = false, force = true) }.exceptionOrNull() is DriveHomeProfileMismatch)
        assertFalse(different.home.hasSettings())
    }

    @Test fun recommendationSlotsRestoreAcrossDifferentAndroidChannelIds() {
        val app = RuntimeEnvironment.getApplication()
        val source = app.getSharedPreferences("launcher-source", Context.MODE_PRIVATE)
        val target = app.getSharedPreferences("launcher-target", Context.MODE_PRIVATE)
        val channel = recommendationPlacementKey("example.tv", "Popular")
        source.edit().putInt("slot.1.feed.example.tv.17", -1).putInt("slot.1.apps", 2)
            .putString("rowOrder.1", "feed.example.tv.17|apps").apply()
        target.edit().putInt("slot.1.feed.example.tv.48", 5).putInt("slot.2.apps", -2).apply()
        target.migrateLauncherRows(1, mapOf("feed.example.tv.48" to channel))
        source.migrateLauncherRows(1, mapOf("feed.example.tv.17" to channel))

        val saved = source.portableLauncherRows(1)
        assertEquals(listOf(LauncherRowPlacement(channel, -1), LauncherRowPlacement("apps", 2)), saved)
        target.restoreLauncherRows(1, target.portableLauncherRows(1), saved)
        assertEquals(saved, target.portableLauncherRows(1))
        assertFalse(target.contains("slot.1.feed.example.tv.48"))
        assertEquals(listOf(LauncherRowPlacement("apps", -2)), target.portableLauncherRows(2))
    }

    @Test fun providerKeysTravelOnlyInAnExplicitEncryptedBackup() = runBlocking {
        val server = Drive("Nuvio ReSeq provider keys - profile 1.json")
        val tv = Device("provider-tv", server)
        val phone = Device("provider-phone", server)
        val payload = JSONObject().put("tmdb", "first-fixture-key").put("gemini", "second-fixture-key")
        val password = "transfer fixture passphrase".toCharArray()
        tv.connect()
        assertEquals(0, server.requests)
        tv.sync.transferProviderKeys(1) { previous ->
            assertNull(previous)
            ProviderKeyEnvelope.seal(payload, password)
        }
        val requests = server.requests
        phone.connect()
        assertEquals(requests, server.requests)
        assertEquals(1, server.revision)
        assertFalse(server.document.toString().contains("fixture-key"))
        assertTrue(runCatching {
            phone.sync.transferProviderKeys(1) { doc ->
                ProviderKeyEnvelope.open(requireNotNull(doc), "incorrect passphrase".toCharArray())
                null
            }
        }.exceptionOrNull() is java.security.GeneralSecurityException)
        phone.sync.transferProviderKeys(1) { doc ->
            val clear = ProviderKeyEnvelope.open(requireNotNull(doc), password)
            assertEquals(payload.getString("tmdb"), clear.getString("tmdb"))
            assertEquals(payload.getString("gemini"), clear.getString("gemini"))
            null
        }
        assertEquals(1, server.revision)
    }

    @Test fun separateInstallationsDiscoverRestoreAndRotateTheSameProfileKey() = runBlocking {
        val server = Drive()
        val tv = Device("tv", server)
        val phone = Device("phone", server)
        tv.connect()
        assertTrue(tv.sync.state.value.connected)
        assertFalse(tv.autoSyncOnDisk())
        assertEquals(0, server.requests)
        tv.key = "tv-fixture-key"
        assertTrue(tv.backup())
        val afterBackup = server.requests
        phone.connect()
        assertEquals(afterBackup, server.requests)
        assertFalse(phone.sync.state.value.autoSync)
        assertFalse(Device("phone", server).sync.state.value.autoSync)
        assertEquals(1, server.revision)
        assertTrue(phone.restore())
        assertEquals(tv.key, phone.key)
        assertEquals(1, server.revision)
        phone.key = "phone-fixture-key"
        assertTrue(phone.backup())
        assertTrue(tv.restore())
        assertEquals(phone.key, tv.key)
        assertEquals(2, server.revision)
        val beforeReconnect = server.requests
        phone.connect()
        assertFalse(phone.autoSyncOnDisk())
        assertEquals(beforeReconnect, server.requests)
        val other = Device("tablet", server, "Different profile")
        assertTrue(runCatching { other.restore() }.isFailure)
        assertNull(other.key)
        assertEquals(2, server.revision)
    }
}
