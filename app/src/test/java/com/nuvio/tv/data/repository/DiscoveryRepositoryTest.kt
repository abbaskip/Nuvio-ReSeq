package com.nuvio.tv.data.repository

import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbDiscoverResponse
import com.nuvio.tv.data.remote.api.TmdbDiscoverResult
import com.nuvio.tv.domain.model.DiscoveryQuery
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import com.squareup.moshi.Moshi
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.util.concurrent.TimeUnit
import com.nuvio.tv.core.tmdb.TmdbCredentialAccess
import com.nuvio.tv.data.remote.api.TmdbGenresResponse
import com.nuvio.tv.data.remote.api.TmdbKeywordSearchResponse
import com.nuvio.tv.data.remote.api.TmdbKeywordSearchResult
import com.nuvio.tv.data.remote.api.TmdbTitleKeywords
import com.nuvio.tv.data.remote.api.TmdbExternalIdsResponse
import kotlinx.coroutines.CancellationException

class DiscoveryRepositoryTest {
    @Test fun tvRecommendationsUseRealTitleIdsAndOnlyManualFiltersEnforceACutoff() = runTest {
        MockWebServer().use { server ->
            val api = Retrofit.Builder().baseUrl(server.url("/3/"))
                .addConverterFactory(MoshiConverterFactory.create(Moshi.Builder().build())).build().create(TmdbApi::class.java)
            val repository = DiscoveryRepository(api, "test")
            val query = DiscoveryQuery(television = true)
            val reason = "Exceptionally good fit though it debuted twelve years ago."
            server.enqueue(MockResponse().setBody("""{"results":[{"id":14,"name":"A series","first_air_date":"2014-04-06","original_language":"en","genre_ids":[18]}]}"""))
            val pool = repository.resolveRecommendations(query, "en", listOf(com.nuvio.tv.core.gemini.SuggestedTitle("A series", 2014, reason)))
            assertEquals(reason, pool.single().reason)
            assertEquals("tmdb:14", pool.single().item.id)
            assertEquals("/3/search/tv", server.takeRequest().requestUrl!!.encodedPath)
            assertTrue(repository.refineRecommendations(pool, query.copy(dateFrom = "2016-12-02"), "en").items.isEmpty())
            assertEquals(1, repository.refineRecommendations(pool, query.copy(genres = setOf(18), originalLanguage = "en"), "en").items.size)
            assertTrue(repository.refineRecommendations(pool, query.copy(titleContains = "blockbuster"), "en").items.isEmpty())
            server.enqueue(MockResponse().setBody("""{"id":14,"status":"Ended","episode_run_time":[45]}"""))
            val detailed = query.copy(runtimeFrom = "40", seriesStatus = "3")
            assertEquals(pool.map { it.item }, repository.refineRecommendations(pool, detailed, "en").items)
            assertEquals("/3/tv/14", server.takeRequest().requestUrl!!.encodedPath)
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun missingCityTagStillFindsTheSequelFromTheHolidayCatalog() = runTest {
        MockWebServer().use { server ->
            val api = Retrofit.Builder().baseUrl(server.url("/3/"))
                .addConverterFactory(MoshiConverterFactory.create(Moshi.Builder().build())).build().create(TmdbApi::class.java)
            val repo = DiscoveryRepository(api, "fixture")
            val query = requireNotNull(com.nuvio.tv.core.gemini.holidayReleaseQuery("90s Christmas movie set in New York City"))
            val holiday = """{"results":[{"id":1,"name":"christmas"}]}"""
            server.enqueue(MockResponse().setBody(holiday))
            server.enqueue(MockResponse().setBody("""{"results":[{"id":2,"name":"new york city"}]}"""))
            server.enqueue(MockResponse().setBody("""{"results":[]}"""))
            server.enqueue(MockResponse().setBody(holiday))
            server.enqueue(MockResponse().setBody("""{"results":[{"id":772,"title":"Home Alone 2: Lost in New York","release_date":"1992-11-20"},{"id":771,"title":"Home Alone","release_date":"1990-11-16","overview":"A kid defends a house in Chicago."}]}"""))
            assertEquals(listOf("tmdb:772"), repo.holidaySettingMatches(query, "en").map { it.id })
            val last = List(5) { server.takeRequest(2, TimeUnit.SECONDS)!!.requestUrl!! }.last()
            assertEquals("1", last.queryParameter("with_keywords"))
            assertEquals("1990-01-01", last.queryParameter("primary_release_date.gte"))
            assertEquals("1999-12-31", last.queryParameter("primary_release_date.lte"))
        }
    }

    @Test fun newYorkChristmasDecadeFallsBackToTheExactSequelAndYear() = runTest {
        MockWebServer().use { server ->
            val api = Retrofit.Builder().baseUrl(server.url("/3/"))
                .addConverterFactory(MoshiConverterFactory.create(Moshi.Builder().build())).build().create(TmdbApi::class.java)
            val repo = DiscoveryRepository(api, "test")
            val query = requireNotNull(com.nuvio.tv.core.gemini.holidayReleaseQuery("Christmas movies set in NYC in the 90s"))
            assertEquals("christmas, new york city", query.keywords)
            assertTrue(query.matchAllKeywords)
            assertEquals("1990-01-01", query.dateFrom)
            assertEquals("1999-12-31", query.dateTo)
            server.enqueue(MockResponse().setBody("""{"results":[{"id":1,"name":"christmas"}]}"""))
            server.enqueue(MockResponse().setBody("""{"results":[{"id":2,"name":"new york city"}]}"""))
            server.enqueue(MockResponse().setBody("""{"results":[]}"""))
            assertTrue(repo.discover(query, "en", 1).items.isEmpty())
            val searches = List(3) { server.takeRequest(2, TimeUnit.SECONDS)!!.requestUrl!! }
            assertEquals("1,2", searches.last().queryParameter("with_keywords"))
            val title = "Home Alone 2"
            server.enqueue(MockResponse().setBody("""{"results":[{"id":1,"title":"Home Alone","release_date":"1990-11-16"},{"id":2,"title":"Home Alone 2: Lost in New York","release_date":"2004-11-20"},{"id":772,"title":"Home Alone 2: Lost in New York","release_date":"1992-11-20","poster_path":"/cover.jpg","overview":"Kevin spends Christmas in Manhattan."}]}"""))
            val item = requireNotNull(repo.resolveSuggestedTitle(query, title, 1992, "en"))
            assertEquals("tmdb:772", item.id)
            assertEquals("1992", item.releaseInfo)
            assertEquals("Kevin spends Christmas in Manhattan.", item.description)
            assertTrue(item.poster!!.endsWith("/cover.jpg"))
            assertEquals(title, server.takeRequest(2, TimeUnit.SECONDS)!!.requestUrl!!.queryParameter("query"))
        }
    }

    @Test fun spokenHolidayDecadeSearchUsesCatalogTagAndReleaseDatesWithoutATitleConstraint() = runTest {
        MockWebServer().use { server ->
            val api = Retrofit.Builder().baseUrl(server.url("/3/"))
                .addConverterFactory(MoshiConverterFactory.create(Moshi.Builder().build())).build().create(TmdbApi::class.java)
            server.enqueue(MockResponse().setBody("""{"results":[{"id":207317,"name":"christmas"}]}"""))
            server.enqueue(MockResponse().setBody("""{"results":[{"id":771,"title":"Home Alone","release_date":"1990-11-16","poster_path":"/poster.jpg","overview":"A boy defends his home."}]}"""))
            val query = requireNotNull(com.nuvio.tv.core.gemini.holidayReleaseQuery("90s Christmas movies"))
            val result = DiscoveryRepository(api, "test").discover(query, "en", 1).items.single()
            assertEquals("Home Alone", result.name)
            assertEquals("A boy defends his home.", result.description)
            assertTrue(result.poster!!.endsWith("/poster.jpg"))
            assertEquals("christmas", server.takeRequest().requestUrl!!.queryParameter("query"))
            val url = server.takeRequest().requestUrl!!
            assertEquals("/3/discover/movie", url.encodedPath)
            assertEquals("207317", url.queryParameter("with_keywords"))
            assertEquals("1990-01-01", url.queryParameter("primary_release_date.gte"))
            assertEquals("1999-12-31", url.queryParameter("primary_release_date.lte"))
        }
    }

    private val api = mockk<TmdbApi>()
    private val movie = TmdbDiscoverResult(id = 99, title = "A Film", releaseDate = "2020-02-04", voteAverage = 7.2, voteCount = 1500)

    @Test fun flickPickCombinesRequiredGenresWithLocalAlternativesAndIsolatesCachedPages() = runTest {
        val query = DiscoveryQuery(genres = setOf(10), matchAllGenres = true, excludedGenres = setOf(40))
        coEvery { api.advancedDiscover("movie", any(), "en", 1, query.tmdbParameters()) } returns Response.success(
            TmdbDiscoverResponse(results = listOf(movie.copy(id = 1, genreIds = listOf(10, 20)),
                movie.copy(id = 2, genreIds = listOf(10, 30)), movie.copy(id = 3, genreIds = listOf(10)))))
        val repo = DiscoveryRepository(api, "test")
        assertEquals(listOf("tmdb:1"), repo.discover(query, "en", 1, setOf(20, 21)).items.map { it.id })
        assertEquals(listOf("tmdb:2"), repo.discover(query, "en", 1, setOf(30, 31)).items.map { it.id })
        assertEquals(3, repo.discover(query, "en", 1).items.size)
    }

    @Test fun titleSearchAnyMergesBothStreamsAndAllChecksBothWordsInEitherOrder() = runTest {
        val clause = movie.copy(id = 1, title = "The Santa Clause")
        val clauseOnly = movie.copy(id = 2, title = "The Clause")
        val santaOnly = movie.copy(id = 3, title = "Santa Buddies")
        coEvery { api.searchTitles("movie", any(), "en", 1, "Clause", false) } returns
            Response.success(TmdbDiscoverResponse(results = listOf(clause, clauseOnly), totalPages = 1))
        coEvery { api.searchTitles("movie", any(), "en", 1, "Santa", false) } returns
            Response.success(TmdbDiscoverResponse(results = listOf(santaOnly, clause), totalPages = 2))
        coEvery { api.searchTitles("movie", any(), "en", 2, "Santa", false) } returns
            Response.success(TmdbDiscoverResponse(results = listOf(movie.copy(title = "Santa Returns")), totalPages = 2))
        val repo = DiscoveryRepository(api, "test")
        val query = DiscoveryQuery(titleContains = "Clause, Santa")
        assertEquals(listOf("The Santa Clause", "Santa Buddies", "The Clause"), repo.discover(query, "en", 1).items.map { it.name })
        assertEquals("Santa Returns", repo.discover(query, "en", 2).items.single().name)
        assertEquals("The Santa Clause", repo.discover(query.copy(matchAllTitles = true), "en", 1).items.single().name)
        coVerify(exactly = 0) { api.searchTitles("movie", any(), "en", 2, "Clause", false) }
    }

    @Test fun allTitleTermsCanFindJamieSpecialsFromEitherSearchPage() = runTest {
        val easy = TmdbDiscoverResult(id = 1, name = "Jamie’s Easy Christmas")
        val family = TmdbDiscoverResult(id = 2, name = "Jamie's Family Christmas")
        val jamieOnly = TmdbDiscoverResult(id = 3, name = "Jamie's Kitchen")
        val christmasOnly = TmdbDiscoverResult(id = 4, name = "White Christmas")
        coEvery { api.searchTitles("tv", any(), "en", 1, "Jamie's", false) } returns
            Response.success(TmdbDiscoverResponse(results = listOf(easy, jamieOnly), totalPages = 1))
        coEvery { api.searchTitles("tv", any(), "en", 1, "Christmas", false) } returns
            Response.success(TmdbDiscoverResponse(results = listOf(christmasOnly), totalPages = 2))
        coEvery { api.searchTitles("tv", any(), "en", 2, "Christmas", false) } returns
            Response.success(TmdbDiscoverResponse(results = listOf(family), totalPages = 2))

        val repo = DiscoveryRepository(api, "test")
        val query = DiscoveryQuery(television = true, titleContains = "Jamie’s, Christmas", matchAllTitles = true)
        val first = repo.discover(query, "en", 1)
        assertEquals(listOf(easy.name), first.items.map { it.name })
        assertTrue(first.hasMore)
        val second = repo.discover(query, "en", 2)
        assertEquals(listOf(family.name), second.items.map { it.name })
        assertFalse(second.hasMore)
        coVerify(exactly = 0) { api.searchTitles("tv", any(), "en", 2, "Jamie's", false) }
    }

    @Test fun quotedTitlePhrasesAreWholeAndTheTitleModifierControlsHowTheyCombine() = runTest {
        val family = TmdbDiscoverResult(id = 1, name = "Jamie’s Family Christmas")
        val jamieOnly = TmdbDiscoverResult(id = 2, name = "Jamie’s Family Christmases")
        val phraseOnly = TmdbDiscoverResult(id = 3, name = "A Family Christmas")
        coEvery { api.searchTitles("tv", any(), "en", 1, "Jamie's", false) } returns
            Response.success(TmdbDiscoverResponse(results = listOf(family, jamieOnly)))
        coEvery { api.searchTitles("tv", any(), "en", 1, "Family Christmas", false) } returns
            Response.success(TmdbDiscoverResponse(results = listOf(phraseOnly, family)))

        val repo = DiscoveryRepository(api, "test")
        val query = DiscoveryQuery(television = true, titleContains = "\"Jamie's\", \"Family Christmas\"")
        assertEquals(listOf(family.name, phraseOnly.name, jamieOnly.name), repo.discover(query, "en", 1).items.map { it.name })
        assertEquals(listOf(family.name), repo.discover(query.copy(matchAllTitles = true), "en", 1).items.map { it.name })
    }

    @Test fun tvTitleSearchChecksChristmasTagsOnMatchingShows() = runTest {
        MockWebServer().use { server ->
            val retrofit = Retrofit.Builder().baseUrl(server.url("/3/"))
                .addConverterFactory(MoshiConverterFactory.create(Moshi.Builder().build())).build().create(TmdbApi::class.java)
            val repo = DiscoveryRepository(retrofit, "test")
            server.enqueue(MockResponse().setBody("""{"total_pages":2,"results":[{"id":1,"name":"Jamie's Easy Christmas"},{"id":3,"name":"Christmas Special"}]}"""))
            server.enqueue(MockResponse().setBody("""{"results":[{"id":10,"name":"christmas"}]}"""))
            server.enqueue(MockResponse().setBody("""{"total_pages":2,"results":[{"id":2,"name":"Jamie's Family Christmas"}]}"""))
            server.enqueue(MockResponse().setBody("""{"results":[{"id":11,"name":"christmas special"}]}"""))

            val query = DiscoveryQuery(television = true, titleContains = "Jamie", keywords = "Christmas")
            val expected = listOf("Jamie's Easy Christmas", "Jamie's Family Christmas")
            for ((index, name) in expected.withIndex()) {
                val page = index + 1
                val result = repo.discover(query, "en", page)
                assertEquals(listOf(name), result.items.map { it.name })
                assertEquals(page == 1, result.hasMore)
                val url = server.takeRequest(2, TimeUnit.SECONDS)!!.requestUrl!!
                assertEquals("/3/search/tv", url.encodedPath)
                assertEquals("Jamie", url.queryParameter("query"))
                assertEquals(page.toString(), url.queryParameter("page"))
                assertEquals("/3/tv/$page/keywords", server.takeRequest(2, TimeUnit.SECONDS)!!.requestUrl!!.encodedPath)
            }
            server.enqueue(MockResponse().setBody("""{"results":[{"id":11,"name":"christmas special"}]}"""))
            assertTrue(repo.discover(query.copy(keywords = "\"Christmas\""), "en", 2).items.isEmpty())
            assertEquals("/3/tv/2/keywords", server.takeRequest(2, TimeUnit.SECONDS)!!.requestUrl!!.encodedPath)

            val twoTags = query.copy(keywords = "\"Christmas\", \"Cooking\"", matchAllTitles = true)
            repeat(2) {
                server.enqueue(MockResponse().setBody("""{"results":[{"id":10,"name":"christmas"}]}"""))
            }
            assertEquals(listOf(expected.first()), repo.discover(twoTags, "en", 1).items.map { it.name })
            assertTrue(repo.discover(twoTags.copy(matchAllKeywords = true), "en", 1).items.isEmpty())
            repeat(2) {
                assertEquals("/3/tv/1/keywords", server.takeRequest(2, TimeUnit.SECONDS)!!.requestUrl!!.encodedPath)
            }
        }
    }

    @Test fun keywordSearchResolvesPaginatedPartialNamesAndExactTagsIntoDiscoverFilters() = runTest {
        MockWebServer().use { server ->
            val retrofit = Retrofit.Builder().baseUrl(server.url("/3/"))
                .addConverterFactory(MoshiConverterFactory.create(Moshi.Builder().build())).build().create(TmdbApi::class.java)
            val repo = DiscoveryRepository(retrofit, "test")
            fun enqueue(body: String) { server.enqueue(MockResponse().setBody(body)) }
            enqueue("""{"total_pages":2,"results":[{"id":1,"name":"santa claus"}]}""")
            enqueue("""{"results":[{"id":2,"name":"secret santa"}]}""")
            enqueue("""{"results":[{"id":3,"name":"christmas"},{"id":4,"name":"christmas eve"}]}""")
            enqueue("""{"results":[{"id":5,"name":"Secret Santa"}]}""")
            val query = DiscoveryQuery(television = true, titleContains = "Santa", keywords = "santa, \"Christmas\"", genres = setOf(35))
            assertEquals("Secret Santa", repo.discover(query, "en", 1).items.single().name)
            for ((term, page) in listOf("santa" to "1", "santa" to "2", "Christmas" to "1")) {
                val url = server.takeRequest(2, TimeUnit.SECONDS)!!.requestUrl!!
                assertEquals("/3/search/keyword", url.encodedPath)
                assertEquals(term, url.queryParameter("query"))
                assertEquals(page, url.queryParameter("page"))
            }
            val url = server.takeRequest(2, TimeUnit.SECONDS)!!.requestUrl!!
            assertEquals("/3/discover/tv", url.encodedPath)
            assertEquals("1|2|3", url.queryParameter("with_keywords"))
            assertEquals("35", url.queryParameter("with_genres"))
            assertEquals("false", url.queryParameter("include_adult"))
        }
    }

    @Test fun allKeywordsCanMatchDifferentTagsWithoutRequiringEveryPartialExpansion() = runTest {
        val santa = TmdbKeywordSearchResult(1, "santa claus")
        val secretSanta = TmdbKeywordSearchResult(2, "secret santa")
        val christmas = TmdbKeywordSearchResult(3, "christmas")
        coEvery { api.searchKeywords(any(), "santa", 1) } returns Response.success(TmdbKeywordSearchResponse(results = listOf(santa, secretSanta)))
        coEvery { api.searchKeywords(any(), "christmas", 1) } returns Response.success(TmdbKeywordSearchResponse(results = listOf(christmas)))
        for (type in listOf("tv", "movie")) {
            val query = DiscoveryQuery(television = type == "tv", keywords = "santa, \"christmas\"", matchAllKeywords = true)
            val params = query.tmdbParameters() + ("with_keywords" to "3")
            coEvery { api.advancedDiscover(type, any(), "en", 1, params) } returns Response.success(
                TmdbDiscoverResponse(results = listOf(movie.copy(id = 1, name = "One"), movie.copy(id = 2, name = "Two"))))
            fun tags(items: List<TmdbKeywordSearchResult>) = if (query.television) TmdbTitleKeywords(tvKeywords = items)
                else TmdbTitleKeywords(movieKeywords = items)
            coEvery { api.getTitleKeywords(type, 1, any()) } returns Response.success(tags(listOf(christmas, secretSanta)))
            coEvery { api.getTitleKeywords(type, 2, any()) } returns Response.success(tags(listOf(christmas)))
            assertEquals(listOf("tmdb:1"), DiscoveryRepository(api, "test").discover(query, "en", 1).items.map { it.id })
        }
    }

    @Test fun missingRequiredKeywordReturnsEmptyAndAnyKeepsKnownTags() = runTest {
        val exact = TmdbKeywordSearchResult(10, "santa claus")
        coEvery { api.searchKeywords(any(), "santa", 1) } returns Response.success(TmdbKeywordSearchResponse(results = listOf(exact)))
        coEvery { api.searchKeywords(any(), "unknown", 1) } returns Response.success(TmdbKeywordSearchResponse(results = emptyList()))
        val repo = DiscoveryRepository(api, "test")
        val any = DiscoveryQuery(keywords = "santa, unknown")
        assertFalse(repo.discover(any.copy(matchAllKeywords = true), "en", 1).hasMore)
        assertTrue(repo.discover(any.copy(keywords = "\"santa\""), "en", 1).items.isEmpty())
        coVerify(exactly = 0) { api.advancedDiscover(any(), any(), any(), any(), any()) }
        coEvery { api.advancedDiscover("movie", any(), "en", 1, any.tmdbParameters() + ("with_keywords" to "10")) } returns
            Response.success(TmdbDiscoverResponse(results = listOf(movie)))
        assertEquals(1, repo.discover(any, "en", 1).items.size)
    }

    @Test fun broadKeywordChecksRealTagsAndRetriesFailedMovieKeywordRequests() = runTest {
        MockWebServer().use { server ->
            val retrofit = Retrofit.Builder().baseUrl(server.url("/3/"))
                .addConverterFactory(MoshiConverterFactory.create(Moshi.Builder().build())).build().create(TmdbApi::class.java)
            val repo = DiscoveryRepository(retrofit, "test")
            val query = DiscoveryQuery(keywords = "a", minimumVotes = "100")
            val page = """{"total_pages":2,"results":[{"id":99,"title":"Holiday"}]}"""
            server.enqueue(MockResponse().setBody("""{"total_pages":600,"results":[]}"""))
            server.enqueue(MockResponse().setBody(page))
            server.enqueue(MockResponse().setResponseCode(429))
            val failure = runCatching { repo.discover(query, "en", 1) }.exceptionOrNull() as DiscoveryException
            assertEquals(DiscoveryFailure.RATE_LIMIT, failure.failure)
            server.enqueue(MockResponse().setBody(page))
            server.enqueue(MockResponse().setBody("""{"keywords":[{"id":12,"name":"santa claus"}]}"""))
            val retried = repo.discover(query, "en", 1)
            assertEquals("Holiday", retried.items.single().name)
            assertTrue(retried.hasMore)
            val paths = List(5) { server.takeRequest(2, TimeUnit.SECONDS)!!.requestUrl!!.encodedPath }
            assertEquals(listOf("/3/search/keyword", "/3/discover/movie", "/3/movie/99/keywords",
                "/3/discover/movie", "/3/movie/99/keywords"), paths)
        }
    }

    @Test
    fun `title filters share raw cached pages without poisoning changed or cleared filters`() = runTest {
        coEvery { api.advancedDiscover(any(), any(), any(), any(), any()) } returns Response.success(
            TmdbDiscoverResponse(results = listOf(movie.copy(id = 1, title = "Alien"),
                movie.copy(id = 2, title = "Other"), movie.copy(id = 3, title = "Alien: Covenant")),
                totalPages = 3, totalResults = 60))
        val repository = DiscoveryRepository(api, "test-key")
        val query = DiscoveryQuery(titleContains = " ALIEN ", genres = setOf(878), minimumVotes = "1000", sort = "release_date.asc")
        val filtered = repository.discover(query, "en", 1)
        assertEquals(listOf("tmdb:1", "tmdb:3"), filtered.items.map { it.id })
        assertTrue(filtered.hasMore)
        // Provider total is retained for pagination; the UI labels only the loaded matches.
        assertEquals(60, filtered.totalResults)
        assertEquals(listOf("tmdb:2"), repository.discover(query.copy(titleContains = "other"), "en", 1).items.map { it.id })
        assertTrue(repository.discover(query.copy(titleContains = "not found"), "en", 1).items.isEmpty())
        assertEquals(3, repository.discover(query.copy(titleContains = ""), "en", 1).items.size)
        coVerify(exactly = 1) { api.advancedDiscover("movie", any(), "en", 1, query.tmdbParameters()) }
        coVerify(exactly = 0) { api.getMovieDetails(any(), any(), any()) }
    }

    @Test
    fun `empty title match page preserves pagination and later matching pages`() = runTest {
        coEvery { api.advancedDiscover(any(), any(), any(), 1, any()) } returns Response.success(
            TmdbDiscoverResponse(results = listOf(movie), totalPages = 2, totalResults = 21))
        coEvery { api.advancedDiscover(any(), any(), any(), 2, any()) } returns Response.success(
            TmdbDiscoverResponse(results = listOf(movie.copy(title = "Wanted Film")), totalPages = 2, totalResults = 21))
        val repository = DiscoveryRepository(api, "test-key")
        val query = DiscoveryQuery(titleContains = "wanted", sort = "release_date.desc")
        val first = repository.discover(query, "en", 1)
        assertTrue(first.items.isEmpty())
        assertTrue(first.hasMore)
        val second = repository.discover(query, "en", 2)
        assertEquals(listOf("Wanted Film"), second.items.map { it.name })
        assertFalse(second.hasMore)
        coVerify(exactly = 1) { api.advancedDiscover(any(), any(), any(), 1, any()) }
        coVerify(exactly = 1) { api.advancedDiscover(any(), any(), any(), 2, any()) }
    }

    @Test
    fun `TV filter matches displayed name including original name fallback but not the description`() = runTest {
        coEvery { api.searchTitles("tv", any(), "en", 1, "star trek", false) } returns Response.success(
            TmdbDiscoverResponse(results = listOf(
                TmdbDiscoverResult(id = 1, name = "Star Trek: Discovery", originalName = "Original"),
                TmdbDiscoverResult(id = 2, name = "Other", overview = "Star Trek"),
                TmdbDiscoverResult(id = 3, originalName = "Star Trek: Voyager"))))
        val repository = DiscoveryRepository(api, "test-key")
        val result = repository.discover(DiscoveryQuery(television = true, titleContains = "star trek"), "en", 1)
        assertEquals(listOf("tmdb:1", "tmdb:3"), result.items.map { it.id })
    }

    @Test
    fun `Santa and Christmas search TMDB titles independently and paginate the selected search`() = runTest {
        MockWebServer().use { server ->
            val retrofitApi = Retrofit.Builder().baseUrl(server.url("/3/"))
                .addConverterFactory(MoshiConverterFactory.create(Moshi.Builder().build())).build().create(TmdbApi::class.java)
            val repository = DiscoveryRepository(retrofitApi, "test-key")
            suspend fun checkSearch(term: String, page: Int, title: String) {
                server.enqueue(MockResponse().setBody("""{"total_pages":2,"results":[{"id":1,"title":"$title"},{"id":2,"title":"Other"}]}"""))
                val result = repository.discover(DiscoveryQuery(titleContains = term), "en", page)
                val url = server.takeRequest(5, TimeUnit.SECONDS)!!.requestUrl!!
                assertEquals("/3/search/movie", url.encodedPath)
                assertEquals(term.trim(), url.queryParameter("query"))
                assertEquals(page.toString(), url.queryParameter("page"))
                assertEquals("false", url.queryParameter("include_adult"))
                assertEquals(listOf(title), result.items.map { it.name })
                assertEquals(page < 2, result.hasMore)
            }
            checkSearch(" Santa ", 1, "The Santa Clause")
            checkSearch("Christmas", 1, "White Christmas")
            checkSearch("Christmas", 2, "A Christmas Story")
            val cached = repository.discover(DiscoveryQuery(titleContains = "Santa", hideWatched = true), "en", 1)
            assertEquals("The Santa Clause", cached.items.single().name)
            server.enqueue(MockResponse().setBody("""{"results":[{"id":3,"title":"Other"}]}"""))
            assertEquals("Other", repository.discover(DiscoveryQuery(), "en", 1).items.single().name)
            assertEquals("/3/discover/movie", server.takeRequest(5, TimeUnit.SECONDS)!!.requestUrl!!.encodedPath)
        }
    }

    @Test
    fun `pages reference lists and watched lookups are invalidated on profile or key changes`() = runTest {
        var current = TmdbCredentialAccess(1, 0, "synthetic-first")
        val repository = DiscoveryRepository(api, { current })
        coEvery { api.advancedDiscover(any(), any(), any(), any(), any()) } returns Response.success(TmdbDiscoverResponse(results = listOf(movie)))
        coEvery { api.getMovieGenres(any(), any()) } returns Response.success(TmdbGenresResponse(emptyList()))
        coEvery { api.getLanguages(any()) } returns Response.success(emptyList())
        coEvery { api.getMovieExternalIds(any(), any()) } returns Response.success(TmdbExternalIdsResponse(id = 99, imdbId = "tt99"))
        suspend fun load() {
            repository.discover(DiscoveryQuery(), "en", 1)
            repository.genres(false, "en")
            repository.languages()
            repository.imdbId(99, false)
        }
        load(); load()
        coVerify(exactly = 1) { api.advancedDiscover(any(), any(), any(), any(), any()) }
        current = TmdbCredentialAccess(1, 1, "synthetic-replacement")
        load()
        current = TmdbCredentialAccess(2, 0, "synthetic-other-profile")
        load()
        coVerify(exactly = 3) { api.advancedDiscover(any(), any(), any(), any(), any()) }
        coVerify(exactly = 3) { api.getMovieGenres(any(), any()) }
        coVerify(exactly = 3) { api.getLanguages(any()) }
        coVerify(exactly = 3) { api.getMovieExternalIds(99, any()) }
        current = TmdbCredentialAccess(2, 1, "")
        val error = runCatching { load() }.exceptionOrNull() as DiscoveryException
        assertEquals(DiscoveryFailure.CONFIGURATION, error.failure)
        coVerify(exactly = 3) { api.advancedDiscover(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `an older credential response cannot populate the active session`() = runTest {
        var current = TmdbCredentialAccess(1, 0, "synthetic-first")
        val repository = DiscoveryRepository(api, { current })
        coEvery { api.advancedDiscover(any(), any(), any(), any(), any()) } answers {
            current = TmdbCredentialAccess(2, 0, "synthetic-other")
            Response.success(TmdbDiscoverResponse(results = listOf(movie)))
        }
        assertTrue(runCatching { repository.discover(DiscoveryQuery(), "en", 1) }.exceptionOrNull() is CancellationException)
        coEvery { api.advancedDiscover(any(), any(), any(), any(), any()) } returns Response.success(TmdbDiscoverResponse(results = listOf(movie.copy(id = 2))))
        assertEquals("tmdb:2", repository.discover(DiscoveryQuery(), "en", 1).items.single().id)
        coVerify(exactly = 1) { api.advancedDiscover(any(), "synthetic-other", any(), any(), any()) }
    }

    @Test
    fun `real Retrofit request encodes combined filters and parses TMDB response`() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"page":1,"total_pages":1,"total_results":1,"results":[{"id":99,"title":"A Film","vote_average":7.2,"vote_count":1500}]}"""))
            val retrofitApi = Retrofit.Builder().baseUrl(server.url("/3/"))
                .addConverterFactory(MoshiConverterFactory.create(Moshi.Builder().build())).build().create(TmdbApi::class.java)
            val result = DiscoveryRepository(retrofitApi, "test-key").discover(
                DiscoveryQuery(genres = setOf(80, 53), excludedGenres = setOf(27), minimumVotes = "1000", sort = "release_date.asc"), "en", 1)
            val url = server.takeRequest(5, TimeUnit.SECONDS)!!.requestUrl!!
            assertEquals("/3/discover/movie", url.encodedPath)
            assertEquals("53|80", url.queryParameter("with_genres"))
            assertEquals("27", url.queryParameter("without_genres"))
            assertEquals("1000", url.queryParameter("vote_count.gte"))
            assertEquals("primary_release_date.asc", url.queryParameter("sort_by"))
            assertEquals("tmdb:99", result.items.single().id)
        }
    }

    @Test
    fun `cached results expire after ten minutes`() = runTest {
        var now = 0L
        coEvery { api.advancedDiscover(any(), any(), any(), any(), any()) } returns Response.success(TmdbDiscoverResponse(results = listOf(movie)))
        val repository = DiscoveryRepository(api, "test-key") { now }
        repository.discover(DiscoveryQuery(), "en", 1)
        now = 9L * 60 * 1_000_000_000
        repository.discover(DiscoveryQuery(), "en", 1)
        coVerify(exactly = 1) { api.advancedDiscover(any(), any(), any(), any(), any()) }
        now = 10L * 60 * 1_000_000_000
        repository.discover(DiscoveryQuery(), "en", 1)
        coVerify(exactly = 2) { api.advancedDiscover(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `missing provider configuration fails before any network call`() = runTest {
        val failed = runCatching { DiscoveryRepository(api, "").discover(DiscoveryQuery(), "en", 1) }.exceptionOrNull()
        assertEquals(DiscoveryFailure.CONFIGURATION, (failed as DiscoveryException).failure)
        coVerify(exactly = 0) { api.advancedDiscover(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `invalid provider credentials are reported as configuration failure`() = runTest {
        coEvery { api.advancedDiscover(any(), any(), any(), any(), any()) } returns Response.error(401, "unauthorized".toResponseBody())
        val failed = runCatching { DiscoveryRepository(api, "test-key").discover(DiscoveryQuery(), "en", 1) }.exceptionOrNull()
        assertEquals(DiscoveryFailure.CONFIGURATION, (failed as DiscoveryException).failure)
    }

    @Test
    fun `page preserves global provider order and does not hydrate individual titles`() = runTest {
        coEvery { api.advancedDiscover(any(), any(), any(), any(), any()) } returns Response.success(
            TmdbDiscoverResponse(results = listOf(movie, movie.copy(id = 2, title = "Older", releaseDate = "1990-01-01")), totalPages = 2, totalResults = 25))
        val repository = DiscoveryRepository(api, "test-key")
        val result = repository.discover(DiscoveryQuery(sort = "vote_average.desc"), "en", 1)
        assertEquals(listOf("tmdb:99", "tmdb:2"), result.items.map { it.id })
        assertEquals("2020-02-04", result.items.first().released)
        assertEquals(1500, result.items.first().voteCount)
        assertTrue(result.hasMore)
        assertEquals(25, result.totalResults)
        coVerify(exactly = 1) { api.advancedDiscover("movie", any(), "en", 1, match { it["sort_by"] == "vote_average.desc" }) }
        coVerify(exactly = 0) { api.getMovieDetails(any(), any(), any()) }
        coVerify(exactly = 0) { api.getMovieExternalIds(any(), any()) }
    }

    @Test
    fun `repeated queries share cached pages including local watched toggle`() = runTest {
        coEvery { api.advancedDiscover(any(), any(), any(), any(), any()) } returns Response.success(TmdbDiscoverResponse(results = listOf(movie)))
        val repository = DiscoveryRepository(api, "test-key")
        repository.discover(DiscoveryQuery(), "en", 1)
        repository.discover(DiscoveryQuery(hideWatched = true), "en", 1)
        coVerify(exactly = 1) { api.advancedDiscover(any(), any(), any(), any(), any()) }
        repository.discover(DiscoveryQuery(), "fr", 1)
        repository.discover(DiscoveryQuery(television = true), "en", 1)
        repository.discover(DiscoveryQuery(), "en", 2)
        repository.discover(DiscoveryQuery(minimumVotes = "1000"), "en", 1)
        coVerify(exactly = 5) { api.advancedDiscover(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `rate limited failures are explicit and are not cached`() = runTest {
        coEvery { api.advancedDiscover(any(), any(), any(), any(), any()) } returnsMany listOf(
            Response.error(429, "limited".toResponseBody()), Response.success(TmdbDiscoverResponse(results = listOf(movie))))
        val repository = DiscoveryRepository(api, "test-key")
        val failed = runCatching { repository.discover(DiscoveryQuery(), "en", 1) }.exceptionOrNull()
        assertEquals(DiscoveryFailure.RATE_LIMIT, (failed as DiscoveryException).failure)
        assertEquals(1, repository.discover(DiscoveryQuery(), "en", 1).items.size)
        coVerify(exactly = 2) { api.advancedDiscover(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `pagination stops at TMDB page limit and rejects invalid filters before I O`() = runTest {
        coEvery { api.advancedDiscover(any(), any(), any(), any(), any()) } returns Response.success(TmdbDiscoverResponse(results = listOf(movie), totalPages = 900))
        val repository = DiscoveryRepository(api, "test-key")
        assertFalse(repository.discover(DiscoveryQuery(), "en", 500).hasMore)
        assertTrue(runCatching { repository.discover(DiscoveryQuery(), "en", 501) }.isFailure)
        assertTrue(runCatching { repository.discover(DiscoveryQuery(minimumVotes = "bad"), "en", 1) }.isFailure)
        coVerify(exactly = 1) { api.advancedDiscover(any(), any(), any(), any(), any()) }
    }
}
