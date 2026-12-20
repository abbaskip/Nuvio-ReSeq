package com.nuvio.tv.ui.wallpaper

import android.content.Context
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

private const val COMMONS_AGENT = "NuvioReSeq/2.2 (https://github.com/abbaskip/Nuvio-ReSeq; Android TV)"
internal val commonsWallpapers = WallpaperFeed(::parseCommonsPhotos, ::commonsRequest)

internal data class CommonsPhoto(
    val url: String,
    val title: String,
    val artistHtml: String,
    val license: String,
    val licenseUrl: String,
    val pageId: Long
)

internal fun commonsCategoryName(input: String): String? {
    val trimmed = input.trim().replace('_', ' ')
    val name = if (trimmed.startsWith("Category:", ignoreCase = true)) trimmed.substringAfter(':').trim() else trimmed
    return name.takeIf {
        it.length in 1..240 && "://" !in it &&
            it.none { ch -> ch.isISOControl() || ch in "#<>[]|{}" }
    }
}

internal fun commonsRequest(category: String): Request {
    val name = requireNotNull(commonsCategoryName(category))
    val url = "https://commons.wikimedia.org/w/api.php".toHttpUrl().newBuilder()
        .addQueryParameter("action", "query")
        .addQueryParameter("format", "json")
        .addQueryParameter("formatversion", "2")
        .addQueryParameter("generator", "categorymembers")
        .addQueryParameter("gcmtitle", "Category:$name")
        .addQueryParameter("gcmtype", "file")
        .addQueryParameter("gcmlimit", "50")
        .addQueryParameter("prop", "imageinfo")
        .addQueryParameter("iiprop", "url|size|mime|extmetadata")
        .addQueryParameter("iiextmetadatafilter", "Artist|LicenseShortName|LicenseUrl")
        .addQueryParameter("iiurlwidth", "1920")
        .build()
    return Request.Builder().url(url).header("User-Agent", COMMONS_AGENT)
        .header("Accept", "application/json").build()
}

internal fun commonsImageRequest(context: Context, url: String): ImageRequest =
    ImageRequest.Builder(context).data(url).size(1920, 1080)
        .httpHeaders(NetworkHeaders.Builder().set("User-Agent", COMMONS_AGENT).build())
        .build()

private fun JsonObject.field(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull

internal fun parseCommonsPhotos(json: String): List<CommonsPhoto> {
    val response = Json.parseToJsonElement(json) as? JsonObject ?: return emptyList()
    val pages = (response["query"] as? JsonObject)?.get("pages") as? JsonArray ?: return emptyList()
    return pages.take(50).mapNotNull { item ->
        val page = item as? JsonObject ?: return@mapNotNull null
        val info = (page["imageinfo"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return@mapNotNull null
        val width = info.field("width")?.toIntOrNull() ?: return@mapNotNull null
        val height = info.field("height")?.toIntOrNull() ?: return@mapNotNull null
        if (info.field("mime") != "image/jpeg" || width < 1920 || width.toDouble() / height !in 1.4..2.35) {
            return@mapNotNull null
        }
        // Only use the scaled Commons copy. Originals can be very large on a TV.
        val url = info.field("thumburl")?.toHttpUrlOrNull() ?: return@mapNotNull null
        if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            (url.host != "thumb.wikimedia.org" && url.host != "upload.wikimedia.org") ||
            !url.encodedPath.startsWith("/wikipedia/commons/thumb/")) return@mapNotNull null
        val metadata = info["extmetadata"] as? JsonObject
        fun credit(key: String) = (metadata?.get(key) as? JsonObject)?.field("value").orEmpty()
        CommonsPhoto(
            url = url.toString(),
            title = page.field("title")?.removePrefix("File:") ?: return@mapNotNull null,
            artistHtml = credit("Artist"),
            license = credit("LicenseShortName"),
            licenseUrl = credit("LicenseUrl"),
            pageId = page.field("pageid")?.toLongOrNull() ?: return@mapNotNull null
        )
    }.distinctBy { it.url }
}
