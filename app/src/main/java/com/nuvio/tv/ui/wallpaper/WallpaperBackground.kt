package com.nuvio.tv.ui.wallpaper

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.DocumentsContract
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import coil3.compose.AsyncImage
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.nuvio.tv.domain.model.WallpaperPreferences
import com.nuvio.tv.domain.model.WallpaperSource
import com.nuvio.tv.domain.model.isPlaceholder
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.TimeUnit

internal val subredditName = Regex("[A-Za-z0-9_]{2,21}")
internal val LocalHomeAppShortcutFocus = staticCompositionLocalOf<MutableState<String?>?> { null }
internal val LocalHomeWallpaper = staticCompositionLocalOf { WallpaperPreferences() }
private const val WALLPAPER_LIMIT = 300
private const val FEED_REFRESH_MS = 60 * 60 * 1_000L
private const val FEED_RETRY_MS = 5 * 60 * 1_000L

@Composable
internal fun WallpaperBackground(
    visible: Boolean = true,
    mediaBackdrop: String? = null,
    preferences: WallpaperPreferences = LocalHomeWallpaper.current
) {
    if (preferences.source == WallpaperSource.NONE && mediaBackdrop == null) return
    val context = LocalContext.current
    val background = NuvioTheme.colors.Background
    var foreground by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        foreground = true
        onPauseOrDispose { foreground = false }
    }
    var failedMedia by remember(mediaBackdrop) { mutableStateOf(false) }
    val media = mediaBackdrop?.takeUnless { failedMedia || it.isPlaceholder() || it.isBlank() }
    val fallback = visible && foreground && media == null && preferences.source != WallpaperSource.NONE
    val result by produceState<Pair<WallpaperPreferences, List<String>>?>(null, context, preferences, fallback) {
        if (!fallback) return@produceState
        delay(140)
        value = preferences to withContext(Dispatchers.IO) { wallpaperCandidates(context, preferences) }
        if (preferences.source == WallpaperSource.REDDIT || preferences.source == WallpaperSource.WIKIMEDIA) {
            while (true) {
                delay(if (value?.second.isNullOrEmpty()) FEED_RETRY_MS else FEED_REFRESH_MS)
                value = preferences to withContext(Dispatchers.IO) { wallpaperCandidates(context, preferences) }
            }
        }
    }
    val candidates = result?.takeIf { it.first == preferences }?.second.orEmpty()
    val interval = preferences.rotationMinutes.coerceIn(1, 1440) * 60_000L
    val rotation by produceState(SystemClock.elapsedRealtime() / interval, interval, fallback, candidates.size) {
        value = SystemClock.elapsedRealtime() / interval
        if (!fallback || candidates.size < 2) return@produceState
        while (true) {
            val now = SystemClock.elapsedRealtime()
            value = now / interval
            delay(interval - now % interval)
        }
    }
    var failureOffset by remember(candidates, rotation, preferences) { mutableIntStateOf(0) }
    val wallpaper = if (fallback && failureOffset < candidates.size) {
        candidates[((rotation + failureOffset) % candidates.size).toInt()]
    } else null
    val model = media ?: wallpaper
    if (model == null) return
    val animated = media == null && preferences.source == WallpaperSource.ANIMATED
    val commons = wallpaper != null && preferences.source == WallpaperSource.WIKIMEDIA
    val request = remember(context, model, animated, commons) {
        if (commons) commonsImageRequest(context, model) else ImageRequest.Builder(context)
            .data(Uri.parse(model))
            .size(if (animated) 960 else 1920, if (animated) 540 else 1080)
            .memoryCachePolicy(if (animated) CachePolicy.DISABLED else CachePolicy.ENABLED)
            .build()
    }
    Box(Modifier.fillMaxSize()) {
        AsyncImage(
            model = request,
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
            onError = { if (media == null) failureOffset++ else failedMedia = true }
        )
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            listOf(background.copy(alpha = 0.50f), background.copy(alpha = 0.38f), background.copy(alpha = 0.86f))
        )))
    }
}

private suspend fun wallpaperCandidates(context: Context, preferences: WallpaperPreferences): List<String> =
    when (preferences.source) {
        WallpaperSource.NONE -> emptyList()
        WallpaperSource.REDDIT -> redditWallpapers.images(preferences.subreddit.lowercase())
        WallpaperSource.WIKIMEDIA -> commonsWallpapers.images(preferences.commonsCategory).map { it.url }
        else -> localImageCandidates(context, preferences.locations, preferences.source == WallpaperSource.FOLDER)
    }

internal fun persistImageGrants(context: Context, files: List<Uri>): List<Uri> =
    files.distinct().take(WALLPAPER_LIMIT).filter { uri ->
        uri.scheme == "content" && runCatching {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }.isSuccess
    }

internal fun localImageCandidates(context: Context, locations: Collection<String>, folder: Boolean): List<String> {
    if (folder) return folderWallpapers(context, locations.firstOrNull())
    val grants = context.contentResolver.persistedUriPermissions.filter { it.isReadPermission }
        .mapTo(mutableSetOf()) { it.uri.toString() }
    return locations.take(WALLPAPER_LIMIT).filter(grants::contains).distinct()
}

private fun folderWallpapers(context: Context, location: String?): List<String> {
    val tree = location?.let(Uri::parse)?.takeIf { it.scheme == "content" } ?: return emptyList()
    return runCatching {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_MIME_TYPE)
        context.contentResolver.query(children, columns, null, null, null)?.use { cursor ->
            buildList {
                var scanned = 0
                while (size < WALLPAPER_LIMIT && scanned++ < 2_000 && cursor.moveToNext()) {
                    if (cursor.getString(1)?.startsWith("image/") == true) {
                        add(DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0)).toString())
                    }
                }
            }.sorted()
        }.orEmpty()
    }.getOrDefault(emptyList())
}

private val redditWallpapers = WallpaperFeed(::redditImageUrls) { name ->
    require(subredditName.matches(name))
    Request.Builder().url("https://www.reddit.com/r/$name/hot.json?limit=40&raw_json=1")
        .header("User-Agent", "android:io.github.abbaskip.nuvioreseq:wallpaper (ReSeq TV)")
        .header("Accept", "application/json")
        .build()
}

internal class WallpaperFeed<T>(
    private val parse: (String) -> List<T>,
    private val request: (String) -> Request
) {
    private data class Feed<T>(val images: List<T>, val refreshAt: Long)

    private val mutex = Mutex()
    private val cache = linkedMapOf<String, Feed<T>>()
    private val client by lazy {
        OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS).followRedirects(false).build()
    }

    suspend fun images(name: String): List<T> {
        return mutex.withLock {
            val now = SystemClock.elapsedRealtime()
            val previous = cache[name]
            if (previous != null && previous.refreshAt > now) return@withLock previous.images
            val images = runCatching {
                client.newCall(request(name)).execute().use { response ->
                    check(response.isSuccessful)
                    val source = checkNotNull(response.body).source()
                    source.request(2_000_001)
                    check(source.buffer.size <= 2_000_000)
                    parse(source.readUtf8())
                }
            }.getOrNull()
            val feed = Feed(images ?: previous?.images.orEmpty(), now + if (images.isNullOrEmpty()) FEED_RETRY_MS else FEED_REFRESH_MS)
            if (cache.size >= 8 && name !in cache) cache.remove(cache.keys.first())
            cache[name] = feed
            feed.images
        }
    }
}

internal fun redditImageUrls(json: String): List<String> {
    val posts = JSONObject(json).optJSONObject("data")?.optJSONArray("children") ?: return emptyList()
    return buildList {
        for (index in 0 until minOf(posts.length(), 40)) {
            val post = posts.optJSONObject(index)?.optJSONObject("data") ?: continue
            if (post.optBoolean("over_18") || post.optBoolean("spoiler")) continue
            val direct = post.optString("url_overridden_by_dest")
            val preview = post.optJSONObject("preview")?.optJSONArray("images")
                ?.optJSONObject(0)?.optJSONObject("source")?.optString("url").orEmpty()
            val url = sequenceOf(direct, preview).map { it.replace("&amp;", "&") }.firstOrNull { candidate ->
                val uri = runCatching { URI(candidate) }.getOrNull() ?: return@firstOrNull false
                uri.scheme == "https" && uri.rawUserInfo == null && uri.port == -1 &&
                    (uri.host == "i.redd.it" || uri.host == "preview.redd.it" || uri.host == "i.reddituploads.com")
            }
            if (url != null) add(url)
        }
    }.distinct()
}
