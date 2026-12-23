package com.nuvio.tv.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.network.safeApiCall
import com.nuvio.tv.data.local.AddonPreferences
import com.nuvio.tv.data.remote.api.AddonApi
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.repository.AddonRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

// Availability is a separate lookup. It never adds an add-on to the profile or syncs a manifest.
class StreamingApps @Inject constructor(@ApplicationContext private val context: Context,
    private val preferences: AddonPreferences, addons: AddonRepository, private val api: AddonApi) {
    // Retain opt-outs stored by the previous TV and phone betas.
    val managedByAddon = addons.getInstalledAddons().map(WatchHub::configured).distinctUntilChanged()
    val enabled = combine(preferences.mixedStreamSources, managedByAddon) { saved, managed ->
        WatchHub.KEY !in saved.second && !managed
    }.distinctUntilChanged()

    suspend fun setEnabled(value: Boolean) = preferences.setPlaylistStreamEnabled(WatchHub.KEY, value)

    internal suspend fun search(
        type: String, id: String, profile: Int, title: String?, sources: InstalledSources?,
        managed: (suspend () -> NetworkResult<List<Stream>>)? = null
    ): List<Stream> = withContext(Dispatchers.IO) {
        if (!WatchHub.accepts(type,id)) return@withContext emptyList()
        if (sources != null && sources.apps.isEmpty()) return@withContext emptyList()
        val extra = async {
            if (sources == null || sources.catalogue.isEmpty() || title.isNullOrBlank()) return@async emptyList()
            withTimeoutOrNull(5000) {
                AppCatalogue.sources(title, type, id, sources.region, sources.catalogue)
            }.orEmpty()
        }
        val result = managed?.invoke() ?: watchHub(type, id)
        val hits = extra.await()
        if (result !is NetworkResult.Success && hits.isEmpty()) throw IllegalStateException("Streaming app lookup failed")
        val existing = (result as? NetworkResult.Success)?.data.orEmpty()
        val streams = if (sources == null) existing else mergeAppOffers(sources,
            existing.filter { context.offerAllowed(profile, it) }, hits, type, id)
        context.rememberOfferServices(profile, streams)
        streams.filter { context.offerAllowed(profile,it) }
            .distinctBy { it.externalUrl to it.name }
            .sortedWith(compareBy<Stream> { offerRank(it) }.thenBy { it.description?.startsWith("Choose ") == true })
    }

    private suspend fun watchHub(type: String, id: String): NetworkResult<List<Stream>> {
        val result = safeApiCall(context) { api.getStreams("${WatchHub.URL}/stream/$type/$id.json") }
        if (result !is NetworkResult.Success) return NetworkResult.Error("Streaming app lookup failed")
        val tv = context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        val episode = id.takeIf { type == "series" }
        val offers = result.data.streams.orEmpty()
        val published = if (tv && episode != null && offers.isNotEmpty()) context.episodeLinks(episode) else emptyMap()
        val streams = offers.mapNotNull { dto ->
            val service = videoApp(dto.externalUrl)
            val local = service?.takeUnless { dto.name.orEmpty().contains("Amazon Channel", true) }?.let { published[it] }
            WatchHub.offer(dto, episode, local, tv)
        }
        return NetworkResult.Success(streams)
    }
}

@HiltViewModel
class StreamingAppsSettings @Inject constructor(private val apps: StreamingApps,
    profiles: com.nuvio.tv.core.profile.ProfileManager) : ViewModel() {
    val activeProfileId = profiles.activeProfileId
    val managedByAddon = apps.managedByAddon
    val enabled = apps.enabled
    fun toggle(value: Boolean) { viewModelScope.launch { apps.setEnabled(value) } }
}

internal fun matchesEpisode(requested: String, contentId: String?, season: String?, episode: String?): Boolean {
    if (!WatchHub.accepts("series", requested)) return false
    val (series, s, e) = requested.split(':')
    val actual = contentId?.removePrefix("imdb:") ?: return false
    if (!season.isNullOrBlank() && season.toIntOrNull() != s.toInt()) return false
    if (!episode.isNullOrBlank() && episode.toIntOrNull() != e.toInt()) return false
    return actual == requested || (actual == series && !season.isNullOrBlank() && !episode.isNullOrBlank())
}

// Only read links from an already-authorised TV feed. Cross-check the publishing package
// and host, and never execute the serialized Intent or treat a listing as watch history.
private fun Context.episodeLinks(requested: String): Map<VideoApp, String> {
    if (android.os.Build.VERSION.SDK_INT < 26 || checkSelfPermission(LISTINGS) != PackageManager.PERMISSION_GRANTED) return emptyMap()
    val links = mutableMapOf<VideoApp, String>()
    for (table in listOf("watch_next_program","preview_program")) {
        runCatching {
            contentResolver.query(Uri.parse("content://android.media.tv/$table"),
                arrayOf("package_name","content_id","season_display_number","episode_display_number","intent_uri"),
                null,null,null)?.use { cursor ->
                while (cursor.moveToNext()) {
                    val app = VideoApp.entries.firstOrNull { it.pkg == cursor.getString(0) } ?: continue
                    if (app in links || !matchesEpisode(requested,cursor.getString(1),cursor.getString(2),cursor.getString(3))) continue
                    val raw = cursor.getString(4) ?: continue
                    val url = runCatching { Intent.parseUri(raw,Intent.URI_INTENT_SCHEME).dataString }.getOrNull() ?: continue
                    if (url.startsWith("https://") && videoApp(url) == app) links[app] = url
                }
            }
        }
    }
    return links
}
