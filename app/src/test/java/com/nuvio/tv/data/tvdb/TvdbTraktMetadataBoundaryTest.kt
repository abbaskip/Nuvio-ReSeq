package com.nuvio.tv.data.tvdb

import com.nuvio.tv.data.cache.LookupDisk
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.core.di.ProviderMetadata
import com.nuvio.tv.core.di.RepositoryModule
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.data.local.TraktAuthState
import com.nuvio.tv.data.remote.api.TraktApi
import com.nuvio.tv.data.remote.dto.trakt.TraktEpisodeDto
import com.nuvio.tv.data.remote.dto.trakt.TraktSeasonDto
import com.nuvio.tv.data.repository.*
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.repository.MetaRepository
import io.mockk.*
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Response

class TvdbTraktMetadataBoundaryTest {
    @get:org.junit.Rule val folder = org.junit.rules.TemporaryFolder()

    private fun installed(version: String = "1") = mockk<AddonRepository> {
        every { getInstalledAddons() } returns flowOf(listOf(
            Addon("fixture", "fixture", version = version, description = null, logo = null,
                baseUrl = "https://example.invalid", catalogs = emptyList(), types = emptyList(), resources = emptyList())
        ))
    }

    @Test fun `large native episode lists reload from disk within their profile and provider configuration`() = runTest {
        val provider = tvdbFixtureMeta((1..600).map { Video("tt1234567:1:$it", "Episode $it", null, null, season = 1, episode = it, overview = null) })
        val raw = mockk<MetaRepository> {
            every { getMetaFromAllAddons(any(), any(), any()) } returns flowOf(NetworkResult.Success(provider))
        }
        val active = kotlinx.coroutines.flow.MutableStateFlow(1)
        val profiles = mockk<com.nuvio.tv.core.profile.ProfileManager> { every { activeProfileId } returns active }
        val path = folder.newFolder()
        val first = LookupDisk(path)
        val expected = AddonEpisodeListService(raw, profiles, installed(), first).episodes("tt1234567", "series")
        assertEquals(600, expected.size)
        first.cache.shutdown()
        val second = LookupDisk(path)
        val service = AddonEpisodeListService(raw, profiles, installed(), second)
        assertEquals(expected, service.episodes("tt1234567", "series"))
        verify(exactly = 1) { raw.getMetaFromAllAddons(any(), any(), any()) }
        active.value = 2
        service.episodes("tt1234567", "series")
        AddonEpisodeListService(raw, profiles, installed("2"), second).episodes("tt1234567", "series")
        verify(exactly = 3) { raw.getMetaFromAllAddons(any(), any(), any()) }
        second.cache.shutdown()
    }

    private fun providerEpisodes(): List<Video> {
        val text = javaClass.getResourceAsStream("/tvdb/office-provider-episodes.json")!!.bufferedReader().use { it.readText() }
        return Json.parseToJsonElement(text).jsonArray.map { value ->
            val row = value.jsonObject
            Video(row.getValue("id").jsonPrimitive.content, row.getValue("title").jsonPrimitive.content,
                row["released"]?.jsonPrimitive?.contentOrNull, null, season = row["season"]?.jsonPrimitive?.intOrNull,
                episode = row["episode"]?.jsonPrimitive?.intOrNull, overview = null,
                available = row["available"]?.jsonPrimitive?.booleanOrNull)
        }
    }

    @Test fun `Trakt mapping cache must never be populated with TVDB display metadata`() = runTest {
        val provider = tvdbFixtureMeta(providerEpisodes()).copy(id = "tt0386676")
        val (series, order) = recordedTvdbOrder("office", "alternate")
        val alternate = tvdbEpisodeOverlay(provider, series, order)
        val api = mockk<TraktApi>()
        val auth = mockk<TraktAuthService>()
        coEvery { auth.getCurrentAuthState() } returns TraktAuthState(accessToken = "fixture", refreshToken = "fixture")
        coEvery { auth.executeAuthorizedRequest<List<TraktSeasonDto>>(any()) } coAnswers {
            firstArg<suspend (String) -> Response<List<TraktSeasonDto>>>().invoke("fixture")
        }
        val seasons = provider.videos.filter { (it.season ?: 0) > 0 }.groupBy { it.season!! }.map { (season, videos) ->
            TraktSeasonDto(number = season, episodes = videos.map { TraktEpisodeDto(title = it.title, season = season, number = it.episode) })
        }
        coEvery { api.getShowSeasons(any(), "tt0386676", "episodes") } returns Response.success(seasons)
        // The pre-correction overlay omitted the combined entries from its resolved source table.
        var displayed = alternate.copy(videos = alternate.videos.filter { it.episodeIdentity?.canonicalTvdbEpisodeId == null })
        val decorated = mockk<MetaRepository> {
            every { getMetaFromAllAddons(any(), any(), any()) } answers { flowOf(NetworkResult.Success(displayed)) }
        }
        val profiles = mockk<com.nuvio.tv.core.profile.ProfileManager> { every { activeProfileId } returns kotlinx.coroutines.flow.MutableStateFlow(1) }
        var selectedOrder = true
        val orders = mockk<TvdbOrderStore>()
        coEvery { orders.selected(any(), any()) } answers {
            if (selectedOrder) TvdbOrderPreference(1, "alternate") else null
        }
        val contaminated = TraktEpisodeMappingService(api, auth, AddonEpisodeListService(decorated, profiles, installed(), LookupDisk(folder.newFolder())), profiles, orders)
        contaminated.prefetchAddonEpisodes(listOf(provider.id))
        displayed = provider // Returning to Provider Default does not flush the upstream mapper's cache.
        val wrong = contaminated.resolveAddonEpisodeMapping(provider.id, "series", 4, 14)
        assertNotNull("The fixture must reproduce cached remapping", wrong)
        assertNotEquals(4 to 14, wrong!!.season to wrong.episode)

        selectedOrder = false
        assertNull("Default metadata retains an addon episode that exists", contaminated.resolveAddonEpisodeMapping(provider.id, "series", 4, 14))
        selectedOrder = true
        assertEquals("Returning to an alternate order retains its mapping",
            wrong, contaminated.resolveAddonEpisodeMapping(provider.id, "series", 4, 14))

        val raw = mockk<MetaRepositoryImpl> {
            every { getMetaFromAllAddons(any(), any(), any()) } returns flowOf(NetworkResult.Success(provider))
        }
        val isolated = TraktEpisodeMappingService(api, auth, AddonEpisodeListService(raw, profiles, installed(), LookupDisk(folder.newFolder())), profiles, orders)
        isolated.prefetchAddonEpisodes(listOf(provider.id))
        repeat(3) {
            displayed = if (it % 2 == 0) alternate else provider
            // Upstream returns null for matching structures: retain Trakt's original S4E14.
            assertNull(isolated.resolveAddonEpisodeMapping(provider.id, "series", 4, 14))
        }
        coVerify(exactly = 0) { api.addHistory(any(), any()) }
    }

    @Test fun `injection gives both native Trakt consumers original provider metadata`() {
        for (consumer in listOf(AddonEpisodeListService::class.java, TraktProgressService::class.java)) {
            val parameter = consumer.constructors.single().parameters.single { it.type == MetaRepository::class.java }
            assertNotNull("Native Trakt metadata must bypass the TVDB decorator", parameter.getAnnotation(ProviderMetadata::class.java))
        }
        val binding = RepositoryModule::class.java.declaredMethods.single { it.getAnnotation(ProviderMetadata::class.java) != null }
        assertEquals(MetaRepositoryImpl::class.java, binding.parameterTypes.single())
    }
}
