package com.nuvio.tv.launcher

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

// A regional broadcaster always uses its own catalogue. International services use the
// profile's streaming region. Prefer the TV package when both TV and phone apps exist.
internal enum class SearchService(
    val label: String, val country: String?, codes: String, packages: String, hosts: String
) {
    NINE("9Now", "AU", "nnw", "au.com.ninenow.ctv au.com.mi9.jumpin.app", "9now.com.au"),
    SEVEN("7plus", "AU", "spl", "au.com.seven.plus com.swm.live", "7plus.com.au"),
    TEN("10", "AU", "tpl", "au.com.tenplay", "10.com.au 10play.com.au"),
    ABC("ABC iview", "AU", "ivw", "au.net.abc.iview", "iview.abc.net.au"),
    SBS("SBS On Demand", "AU", "sbs", "com.sbs.ondemand.tv com.sbs.ondemand.android", "sbs.com.au"),
    STAN("Stan", "AU", "stn", "au.com.stan.and", "stan.com.au"),
    BINGE("BINGE", "AU", "bng", "au.com.streamotion.ares.tv", "binge.com.au"),
    BBC("BBC iPlayer", "GB", "bbc", "bbc.iplayer.android uk.co.freeview.bbc com.nvidia.bbciplayer", "bbc.co.uk bbc.com"),
    ITV("ITVX", "GB", "itv itp", "air.ITVMobilePlayer uk.co.freeview.itv", "itv.com"),
    FOUR("Channel 4", "GB", "al4 a4p", "com.novoda.all4 com.channel4.ondemand uk.co.freeview.ch4_vod", "channel4.com"),
    FIVE("5", "GB", "myf", "com.channel5.my5 com.mobileiq.demand5", "my5.tv channel5.com"),
    PBS("PBS", "US", "pbs", "com.pbs.video", "pbs.org"),
    CW("The CW", "US", "tcw", "com.cw.tv.android com.cw.fullepisodes.android", "cwtv.com"),
    HULU("Hulu", "US", "hlu", "com.hulu.livingroomplus com.hulu.plus", "hulu.com"),
    PEACOCK("Peacock", "US", "pct pcp", "com.peacocktv.peacockandroid com.peacock.peacockfiretv", "peacocktv.com"),
    TVNZ("TVNZ+", "NZ", "tnz", "nz.co.tvnz.ondemand.tv nz.co.tvnz.ondemand.phone.android", "tvnz.co.nz"),
    THREE("ThreeNow", "NZ", "thn", "com.mediaworks.android.tv com.mediaworks.android", "threenow.co.nz"),
    ARD("ARD Mediathek", "DE", "dem", "de.swr.avp.ard.tv de.swr.avp.ard", "ardmediathek.de"),
    ZDF("ZDF", "DE", "zdf", "com.zdf.android.mediathek", "zdf.de"),
    RTVE("RTVE Play", "ES", "rtv", "com.rtve.androidtv rtve.tablet.android", "rtve.es"),
    RAI("RaiPlay", "IT", "rai", "it.rainet.androidtv it.rainet", "raiplay.it"),
    TUBI("Tubi", null, "tbv", "com.tubitv com.tubitv.ott.tubi", "tubitv.com"),
    PLUTO("Pluto TV", null, "ptv", "tv.pluto.android", "pluto.tv"),
    PLEX("Plex", null, "plx", "com.plexapp.android", "plex.tv"),
    NETFLIX("Netflix", null, "nfx nfa", "com.netflix.ninja com.netflix.mediaclient", "netflix.com"),
    DISNEY("Disney+", null, "dnp", "com.disney.disneyplus", "disneyplus.com"),
    PRIME("Prime Video", null, "prv amp", "com.amazon.amazonvideo.livingroom com.amazon.avod.thirdpartyclient",
        "primevideo.com amazon.com amazon.com.au amazon.co.uk amazon.de"),
    APPLE("Apple TV", null, "atp", "com.apple.atve.androidtv.appletv", "tv.apple.com"),
    MAX("HBO Max", null, "mxx", "com.wbd.stream", "max.com hbomax.com"),
    PARAMOUNT("Paramount+", null, "pmp ppe ppp pba", "com.cbs.ott com.cbs.ca com.cbs.app", "paramountplus.com");

    val codes = codes.split(' ')
    val packages = packages.split(' ')
    private val domains = hosts.split(' ')

    fun accepts(url: String): Boolean = secureHost(url)?.let { host ->
        domains.any { host == it || host.endsWith(".$it") }
    } == true
}

private fun secureHost(url: String): String? = runCatching {
    val uri = URI(url)
    uri.host?.lowercase(Locale.ROOT)?.takeIf { uri.scheme == "https" && uri.userInfo == null && uri.port in listOf(-1, 443) }
}.getOrNull()

internal data class AppTarget(val service: SearchService, val pkg: String)
internal data class AppMatch(
    val target: AppTarget, val title: String, val url: String, val image: String?,
    val imdb: String? = null, val kind: String = "series", val price: String? = null
)

internal fun appTargets(installed: Set<String>, enabled: (SearchService) -> Boolean): List<AppTarget> =
    SearchService.entries.mapNotNull { service ->
        val pkg = service.packages.firstOrNull { it in installed } ?: return@mapNotNull null
        if (enabled(service)) AppTarget(service, pkg) else null
    }

private fun JsonObject.string(key: String) = get(key)?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.ifBlank { null }
private fun JsonObject.obj(key: String) = get(key)?.takeIf { it.isJsonObject }?.asJsonObject
private fun JsonObject.objects(key: String) = get(key)?.takeIf { it.isJsonArray }?.asJsonArray
    ?.mapNotNull { if (it.isJsonObject) it.asJsonObject else null }.orEmpty()

internal object AppCatalogue {
    private val client by lazy {
        OkHttpClient.Builder().followRedirects(false).callTimeout(5, TimeUnit.SECONDS).build()
    }

    suspend fun search(query: String, region: String, targets: List<AppTarget>): List<AppMatch> = coroutineScope {
        val jobs = targets.groupBy { it.service.country ?: region.uppercase(Locale.ROOT) }
            .filterKeys { it.matches(Regex("[A-Z]{2}")) }
            .map { (country, apps) ->
                async { fetch(justWatchRequest(query, country, apps))?.let { parseOffers(it, apps) }.orEmpty() }
            }.toMutableList()
        targets.firstOrNull { it.service == SearchService.NINE }?.let { nine ->
            jobs += async {
                val url = "https://tv-api.9now.com.au/v2/pages/search".toHttpUrl().newBuilder()
                    .addQueryParameter("device", "web").addQueryParameter("q", query).build()
                fetch(Request.Builder().url(url).build())?.let { parseNine(it, nine) }.orEmpty()
            }
        }
        jobs.awaitAll().flatten()
    }

    // Keep the user's query in GraphQL variables. Both the title and offer filters are
    // limited to the services installed and enabled in this profile.
    internal fun justWatchRequest(query: String, country: String, apps: List<AppTarget>, series: Boolean = false): Request {
        val seasons = if (series) """
            ... on Show { seasons { id content(country: ${'$'}country, language: "en") { seasonNumber } } }
        """ else ""
        val document = """
            query AppSearch(${'$'}q: String!, ${'$'}country: Country!, ${'$'}apps: [String!]!) {
              popularTitles(country: ${'$'}country, first: 24, filter: { searchQuery: ${'$'}q, packages: ${'$'}apps }) {
                edges { node {
                  objectType
                  $seasons
                  content(country: ${'$'}country, language: "en") {
                    title posterUrl backdrops { backdropUrl } externalIds { imdbId }
                  }
                  offers(country: ${'$'}country, platform: WEB, filter: { packages: ${'$'}apps }) {
                    package { shortName } standardWebURL monetizationType
                  }
                } }
              }
            }
        """.trimIndent()
        return request(document, country, apps) { addProperty("q", query) }
    }

    private fun request(document: String, country: String, apps: List<AppTarget>, extra: JsonObject.() -> Unit): Request {
        val variables = JsonObject().apply {
            extra()
            addProperty("country", country)
            add("apps", com.google.gson.JsonArray().apply { apps.forEach { it.service.codes.forEach(::add) } })
        }
        val body = JsonObject().apply { addProperty("query", document); add("variables", variables) }
        return Request.Builder().url("https://apis.justwatch.com/graphql")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
    }

    internal fun parseOffers(root: JsonObject, apps: List<AppTarget>): List<AppMatch> = buildList {
        for (edge in root.obj("data")?.obj("popularTitles")?.objects("edges").orEmpty()) {
            val node = edge.obj("node") ?: continue
            val kind = when (node.string("objectType")) {
                "SHOW" -> "series"
                "MOVIE" -> "movie"
                else -> continue
            }
            val content = node.obj("content") ?: continue
            val title = content.string("title") ?: continue
            val imdb = content.obj("externalIds")?.string("imdbId")?.takeIf { it.matches(Regex("tt[0-9]{7,10}")) }
            val path = content.objects("backdrops").firstOrNull()?.string("backdropUrl") ?: content.string("posterUrl")
            val image = path?.takeIf { it.startsWith("/backdrop/") || it.startsWith("/poster/") }?.let {
                val size = if (it.startsWith("/backdrop/")) "s640" else "s592"
                "https://images.justwatch.com" + it.replace("{profile}", size).replace("{format}", "webp")
            }
            addAll(links(node, apps, title, image, imdb, kind))
        }
    }

    private fun links(node: JsonObject, apps: List<AppTarget>, title: String, image: String?,
        imdb: String?, kind: String): List<AppMatch> = buildList {
        val seen = mutableSetOf<AppTarget>()
        for (offer in node.objects("offers")) {
            val code = offer.obj("package")?.string("shortName") ?: continue
            val target = apps.firstOrNull { code in it.service.codes } ?: continue
            val price = when (offer.string("monetizationType")) {
                "FREE" -> "Free"
                "ADS" -> "Free with ads"
                "FLATRATE" -> "Subscription"
                else -> continue
            }
            val raw = offer.string("standardWebURL") ?: continue
            val url = when {
                target.service == SearchService.NINE && secureHost(raw) == "9now.app.link" ->
                    raw.toHttpUrlOrNull()?.queryParameter("\$canonical_url") ?: continue
                raw.startsWith("http://") -> "https://" + raw.removePrefix("http://")
                else -> raw
            }
            if (!target.service.accepts(url) || !seen.add(target)) continue
            add(AppMatch(target, title, url, image, imdb, kind, price))
        }
    }

    // Search supplies candidate IDs only. A show's first offer often opens S1 E1,
    // so look up the requested episode separately and verify both coordinates.
    suspend fun sources(title: String, type: String, id: String, region: String,
        targets: List<AppTarget>): List<AppMatch> = coroutineScope {
        if (!WatchHub.accepts(type, id) || title.isBlank()) return@coroutineScope emptyList()
        val imdb = id.substringBefore(':')
        val series = type == "series"
        targets.groupBy { it.service.country ?: region.uppercase(Locale.ROOT) }
            .filterKeys { it.matches(Regex("[A-Z]{2}")) }
            .map { (country, apps) -> async {
                val root = fetch(justWatchRequest(title.trim().take(200), country, apps, series))
                    ?: return@async emptyList()
                if (!series) return@async movieSources(root, apps, imdb)
                val (_, season, number) = id.split(':')
                val seasonId = seasonId(root, imdb, season.toInt()) ?: return@async emptyList()
                val episode = fetch(episodeRequest(country, apps, seasonId, number.toInt()))
                    ?: return@async emptyList()
                episodeSources(episode, apps, imdb, season.toInt(), number.toInt())
            } }.awaitAll().flatten()
    }

    internal fun movieSources(root: JsonObject, apps: List<AppTarget>, imdb: String) =
        parseOffers(root, apps).filter { it.kind == "movie" && it.imdb == imdb }

    internal fun seasonId(root: JsonObject, imdb: String, season: Int): String? {
        for (edge in root.obj("data")?.obj("popularTitles")?.objects("edges").orEmpty()) {
            val show = edge.obj("node") ?: continue
            if (show.string("objectType") != "SHOW" ||
                show.obj("content")?.obj("externalIds")?.string("imdbId") != imdb) continue
            return show.objects("seasons").firstOrNull {
                it.obj("content")?.string("seasonNumber")?.toIntOrNull() == season
            }?.string("id")
        }
        return null
    }

    private fun episodeRequest(country: String, apps: List<AppTarget>, season: String, number: Int): Request {
        val query = """
            query AppEpisode(${'$'}id: ID!, ${'$'}offset: Int!, ${'$'}country: Country!, ${'$'}apps: [String!]!) {
              node(id: ${'$'}id) { ... on Season {
                episodes(limit: 1, offset: ${'$'}offset) {
                  content(country: ${'$'}country, language: "en") { title seasonNumber episodeNumber }
                  offers(country: ${'$'}country, platform: WEB, filter: { packages: ${'$'}apps }) {
                    package { shortName } standardWebURL monetizationType
                  }
                }
              } }
            }
        """.trimIndent()
        return request(query, country, apps) {
            addProperty("id", season)
            addProperty("offset", number - 1)
        }
    }

    internal fun episodeSources(root: JsonObject, apps: List<AppTarget>, imdb: String,
        season: Int, number: Int): List<AppMatch> {
        val episode = root.obj("data")?.obj("node")?.objects("episodes")?.singleOrNull() ?: return emptyList()
        val content = episode.obj("content") ?: return emptyList()
        if (content.string("seasonNumber")?.toIntOrNull() != season ||
            content.string("episodeNumber")?.toIntOrNull() != number) return emptyList()
        return links(episode, apps, content.string("title").orEmpty(), null, imdb, "series")
    }

    internal fun parseNine(root: JsonObject, target: AppTarget): List<AppMatch> = buildList {
        for (rail in root.objects("results")) for (row in rail.objects("items")) {
            if (row.string("type") != "tv-series") continue
            val title = row.string("name") ?: continue
            val slug = row.string("slug")?.takeIf { it.matches(Regex("[a-zA-Z0-9_-]+")) } ?: continue
            val image = row.obj("image")?.obj("sizes")?.string("w480")
                ?.takeIf { secureHost(it) == "imageresizer.static9.net.au" }
            add(AppMatch(target, title, "https://www.9now.com.au/$slug", image))
        }
    }

    private suspend fun fetch(request: Request): JsonObject? =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resume(null)

                override fun onResponse(call: Call, response: Response) {
                    val matches = response.use {
                        if (!it.isSuccessful) return@use null
                        try {
                            JsonParser.parseReader(it.body.charStream()).asJsonObject
                        } catch (_: Exception) {
                            null
                        }
                    }
                    continuation.resume(matches)
                }
            })
        }
}
