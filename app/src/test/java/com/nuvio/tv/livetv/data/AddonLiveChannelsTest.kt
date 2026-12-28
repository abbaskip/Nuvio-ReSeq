package com.nuvio.tv.livetv.data

import android.app.Application
import com.google.gson.Gson
import com.nuvio.tv.data.remote.api.AddonApi
import com.nuvio.tv.data.remote.dto.*
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.livetv.model.*
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import okio.FileSystem
import okio.ForwardingFileSystem
import okio.Path
import okio.Source
import okio.Path.Companion.toOkioPath
import androidx.datastore.preferences.preferencesDataStoreFile
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import retrofit2.Response
import java.time.Instant
import java.time.ZoneOffset.UTC
import java.time.format.DateTimeFormatter

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class AddonLiveChannelsTest {
    private val descriptor = CatalogDescriptor(
        type = ContentType.fromString("tv"), rawType = "tv", id = "schedule", name = "Channels",
        extra = listOf(CatalogExtra("date"), CatalogExtra("skip"))
    )
    private var addon = Addon(
        id = "fixture.tv", name = "Fixture", version = "1", description = null, logo = null,
        baseUrl = "https://old.example/config?token=a%2Bb", catalogs = listOf(descriptor),
        types = listOf(descriptor.type), resources = emptyList(), behaviorHints = AddonBehaviorHints(epgProvider = true)
    )
    private val source = PlaylistSource(
        id = "addon-source", name = "Fixture · Channels", url = "", addonId = addon.id, addonCatalogType = "tv",
        addonCatalogId = descriptor.id, addonHasGuide = true
    )
    private val prefs = mockk<LiveTvPreferences>(relaxed = true)
    private val api = mockk<AddonApi>()
    private val addons = mockk<AddonRepository>()
    private val gateway = AddonLiveChannels(addons, api, prefs)

    @Test
    fun nativeGuideAndSecondaryOverride() = runBlocking {
        val now = Instant.now()
        val starts = now.minusSeconds(180)
        val ends = now.plusSeconds(1800)
        val date = now.atOffset(UTC).toLocalDate().toString()
        val channel = LiveCatalogChannelDto("provider:news", "News", "tv", genres = listOf("General"))
        val weather = channel.copy(id = "provider:weather", name = "Weather")
        val programme = LiveCatalogProgrammeDto(starts.toString(), ends.toString(), "Native programme")
        val user = MutableStateFlow(LiveUserState())
        coEvery { addons.awaitInstalledAddons(any()) } answers { listOf(addon) }
        coEvery { prefs.currentPlaylists() } returns listOf(source)
        every { prefs.playlists } returns MutableStateFlow(listOf(source))
        every { prefs.userState } returns user
        coEvery { prefs.currentSettings() } returns LiveTvSettings()
        coEvery { prefs.currentHiddenEverywhere() } returns HiddenEverywhere(emptyList())
        coEvery { api.getLiveCatalog(any()) } coAnswers {
            val path = firstArg<String>()
            Response.success(when {
                path.contains("/date=$date") && !path.contains("skip=") ->
                    LiveCatalogResponseDto(metasDetailed = listOf(
                        channel.copy(videos = listOf(programme)),
                        weather.copy(videos = listOf(programme.copy(title = "Weather forecast")))
                    ))
                !path.contains("date=") && !path.contains("skip=") ->
                    LiveCatalogResponseDto(metas = listOf(channel))
                !path.contains("date=") && path.contains("skip=1") ->
                    LiveCatalogResponseDto(metas = listOf(weather))
                else -> LiveCatalogResponseDto(metas = emptyList())
            })
        }
        MockWebServer().use { server ->
            val secondary = EpgSource("secondary", "Secondary guide", server.url("/guide.xml").toString())
            coEvery { prefs.currentEpgSources() } returns listOf(secondary)
            val fmt = DateTimeFormatter.ofPattern("yyyyMMddHHmmss Z").withZone(UTC)
            server.enqueue(MockResponse().setBody("""
                <tv><channel id="other-id"><display-name>News</display-name></channel>
                <programme channel="other-id" start="${fmt.format(starts)}" stop="${fmt.format(ends)}">
                <title>Secondary programme</title></programme></tv>
            """.trimIndent()))
            val context = RuntimeEnvironment.getApplication()
            val db = EpgDatabase(context)
            try {
                val repo = LiveTvRepository(context, prefs, db, mockk(relaxed = true), gateway)
                repo.refreshInternal(forcePlaylists = true, forceEpg = false)
                val imported = repo.channels.value.single { it.tvgId == channel.id }
                val other = repo.channels.value.single { it.tvgId == weather.id }
                assertEquals(addon.displayName, imported.sourceName)
                assertEquals(descriptor.name, imported.group)
                assertEquals("General", imported.addonGenre)
                suspend fun awaitTitle(title: String) = withTimeout(5_000) {
                    repo.programs.first { it[imported.key]?.singleOrNull()?.title == title }
                }
                awaitTitle("Native programme")
                coVerify(exactly = 0) { api.getStreams(any()) }

                val pick = EpgAssignment(secondary.id, "other-id")
                user.value = user.value.copy(epgOverrides = mapOf(imported.key to pick))
                repo.applyEpgChanges(mapOf(imported.key to pick))
                val updated = awaitTitle("Secondary programme")
                assertEquals("Weather forecast", updated[other.key]?.singleOrNull()?.title)

                user.value = user.value.copy(epgOverrides = mapOf(imported.key to EpgAssignment.None))
                repo.applyEpgChanges(mapOf(imported.key to EpgAssignment.None))
                withTimeout(5_000) { repo.programs.first { it[imported.key].isNullOrEmpty() } }

                user.value = user.value.copy(epgOverrides = emptyMap())
                repo.applyEpgChanges(mapOf(imported.key to null))
                awaitTitle("Native programme")

                addon = addon.copy(baseUrl = "https://new.example/setup?token=a%2Bb")
                coEvery { api.getStreams(any()) } coAnswers {
                    val url = firstArg<String>().toHttpUrl()
                    assertEquals("new.example", url.host)
                    assertEquals(listOf("setup", "stream", "tv", "provider:news.json"), url.pathSegments)
                    assertEquals("a+b", url.queryParameter("token"))
                    Response.success(StreamResponseDto(listOf(StreamDto(
                        url = "https://media.example/channel.m3u8",
                        behaviorHints = BehaviorHintsDto(proxyHeaders = ProxyHeadersDto(request = mapOf("Referer" to "https://fixture.example")))
                    ))))
                }
                val resolved = gateway.resolve(imported)
                assertEquals("https://media.example/channel.m3u8", resolved.url)
                assertEquals("https://fixture.example", resolved.headers["Referer"])
                assertEquals(imported.key, resolved.key)
            } finally { db.close() }
        }
    }

    @Test
    fun selectedImportsAndPinsSurviveRefreshAndUseOnePlaylistPerInstallation() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val profiles = mockk<com.nuvio.tv.core.profile.ProfileManager>()
        every { profiles.activeProfileId } returns MutableStateFlow(1)
        // Android permits replacing a file while older readers finish. On the Windows
        // test host, detach just these small preference reads from their native handles.
        val fileSystem = object : ForwardingFileSystem(FileSystem.SYSTEM) {
            @Synchronized override fun source(file: Path): Source =
                super.source(file).use { input -> Buffer().apply { writeAll(input) } }

            @Synchronized override fun atomicMove(source: Path, target: Path) =
                super.atomicMove(source, target)
        }
        val settings = LiveTvPreferences(context, profiles, fileSystem)
        val first = addon.copy(behaviorHints = null)
        val second = first.copy(baseUrl = "https://second.example/setup")
        coEvery { addons.awaitInstalledAddons(any()) } returns listOf(first, second)
        val news = LiveCatalogChannelDto("news/hd:1", "News", "tv", genres = listOf("Local"))
        val sport = news.copy(id = "sport", name = "Sport")
        var rows = listOf(news, sport, news)
        coEvery { api.getLiveCatalog(any()) } coAnswers {
            val page = if (firstArg<String>().contains("skip=")) emptyList() else rows
            Response.success(LiveCatalogResponseDto(metas = page))
        }
        val db = EpgDatabase(context)
        try {
            val repo = LiveTvRepository(context, settings, db, mockk(relaxed = true), AddonLiveChannels(addons, api, settings))
            val (a, b) = repo.addonCatalogs()
            val choices = repo.addonChoices(a)
            assertEquals(listOf("News", "Sport"), choices.map { it.title })
            val (one, two) = choices.map { it.ref }
            suspend fun waitForNames(vararg expected: String) {
                withTimeout(15_000) { repo.channels.first { list -> list.map { it.name } == expected.toList() } }
            }
            repo.saveAddonChannels(a, setOf(one))
            waitForNames("News")
            val original = settings.currentPlaylists().single()
            assertEquals(setOf(one), original.addonChannelRefs)
            val key = repo.channels.value.single().key
            assertEquals("${original.id}|$one", key)

            // Switching the selection on an identical M3U must invalidate the saved channel list.
            // Hold the previous snapshot open while the real DataStore replaces it.
            val path = context.preferencesDataStoreFile("live_tv").toOkioPath()
            fileSystem.source(path).use { previous ->
                repo.saveAddonChannels(a, setOf(two), original)
                assertTrue(previous.read(Buffer(), 1) > 0)
            }
            waitForNames("Sport")
            rows = listOf(news.copy(name = "Renamed"), sport, news.copy(id = "new", name = "New"))
            repo.refreshInternal(forcePlaylists = true, forceEpg = false)
            assertEquals(listOf("Sport"), repo.channels.value.map { it.name })
            assertEquals("My Channels", repo.saveAddonChannels(a, null, pin = one))
            waitForNames("Renamed", "Sport")
            repo.saveAddonChannels(a, null, pin = one)
            repo.saveAddonChannels(b, null, pin = one)
            waitForNames("Renamed", "Sport", "Renamed")
            val sources = settings.currentPlaylists()
            assertEquals(2, sources.size)
            assertEquals(setOf(one, two), sources.first().addonChannelRefs)
            assertEquals(setOf(one), sources.last().addonChannelRefs)
            assertEquals(listOf(key, "${sources.last().id}|$one"), settings.userState.first().customGroups.single().channelKeys)

            repo.saveAddonChannels(a, null, sources.first())
            waitForNames("Renamed", "Sport", "New", "Renamed")
            repo.saveAddonChannels(a, null, pin = two)
            assertNull(settings.currentPlaylists().first().addonChannelRefs)
            repo.refreshInternal(forcePlaylists = true, forceEpg = false)
            val beforeReload = repo.channels.value
            assertTrue(repo.loadSavedChannels())
            assertEquals(beforeReload, repo.channels.value)
            assertEquals(4, repo.channels.value.size)
            assertEquals(2, repo.channels.value.map { it.guidePlaylistId }.distinct().size)
            assertEquals(a.descriptor.name, repo.channels.value.first().group)
            coVerify(exactly = 0) { api.getStreams(any()) }
        } finally { db.close() }
    }

    @Test
    fun discoveryFiltersEventsAndSearchOnlyCatalogs() {
        val sports = descriptor.copy(id = "upcoming-events", name = "Upcoming events")
        val search = descriptor.copy(id = "search", extra = listOf(CatalogExtra("search", isRequired = true)))
        val dateOnly = descriptor.copy(extra = listOf(CatalogExtra("date", isRequired = true)))
        val catalogs = AddonLiveChannels.channelCatalogs(
            listOf(addon.copy(catalogs = listOf(sports, search, dateOnly)), addon.copy(id = "disabled", enabled = false))
        )
        assertEquals(listOf(dateOnly), catalogs.map { it.descriptor })
        assertTrue(catalogs.single().hasGuide)
    }

    @Test
    fun cachedCatalogWithoutLegacyGenresRemainsUsable() {
        val gson = Gson()
        val original = descriptor.copy(genres = listOf("Example"))
        val olderJson = gson.toJsonTree(original).asJsonObject.apply { remove("genres") }
        val restored = gson.fromJson(olderJson, CatalogDescriptor::class.java)
        assertEquals(descriptor.hashCode(), restored.hashCode())
        assertEquals(descriptor, restored)
    }
}
