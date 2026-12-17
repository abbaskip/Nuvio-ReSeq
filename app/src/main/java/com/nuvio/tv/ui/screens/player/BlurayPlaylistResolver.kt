package com.nuvio.tv.ui.screens.player

import android.net.Uri
import android.util.Log
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

internal object BlurayPlaylistResolver {
    private const val TAG = "BlurayResolver"
    private const val BDAV_PACKET_SIZE = 192
    private const val TS_SYNC_BYTE = 0x47
    private const val HTTP_PROBE_BYTES = 256 * 1024
    private const val HTTP_LISTING_BYTES = 512 * 1024
    private const val HTTP_MPLS_BYTES = 1024 * 1024
    private const val MAX_CLIP_REPEATS = 2
    private const val MAX_HTTP_PLAYLISTS = 1000
    private const val HTTP_PLAYLIST_THREADS = 8
    private const val MIN_TITLE_MS = 60_000L
    private const val MAX_TITLES = 30
    private val CLIP_PATH = Regex("(?i)/BDMV/(STREAM)/(\\d{5})\\.(m2ts)$")

    data class ResolvedBluraySource(
        val playlistFile: File,
        val segments: List<File>,
        /** Each segment's play item duration, from the playlist. */
        val durationsMs: List<Long> = emptyList()
    )

    /** What a probe of a failed HTTP stream found. */
    sealed interface RemoteLayout {
        /** The stream itself is a BDAV clip (192-byte packets), whatever its name says. */
        data object BdavClip : RemoteLayout

        /** The stream is a web directory listing of a Blu-ray folder; play its longest playlist. */
        data class Playlist(
            val name: String,
            val segmentUrls: List<String>,
            val durationsMs: List<Long> = emptyList()
        ) : RemoteLayout
    }

    /**
     * What the playlists beside a clip say: the feature the clip belongs to, when it names more
     * clips than this one, and the disc's titles, longest first.
     */
    data class DiscProbe(
        val feature: RemoteLayout.Playlist?,
        /** The playlist the clip plays as, itself or the feature; null when none names it. */
        val currentTitle: String?,
        val titles: List<RemoteLayout.Playlist>
    )

    data class ParsedMpls(
        val name: String,
        val clipIds: List<String>,
        val duration90kHz: Long,
        /** Each clip's play item duration, in the playlist's 45 kHz ticks. */
        val itemTicks: List<Long> = emptyList()
    ) {
        fun itemDurationMs(index: Int): Long = (itemTicks.getOrNull(index) ?: 0L) / 45

        /** Play items run on a 45 kHz clock, whatever [duration90kHz] says. */
        val durationMs: Long get() = duration90kHz / 45
    }

    private data class BlurayLocation(
        val bdmvDir: File,
        val explicitPlaylist: File?
    )

    /** Blu-ray (.m2ts) and AVCHD (.mts) clips are BDAV. HDV .m2t files use plain 188-byte packets. */
    fun isLikelyBdavM2tsUrl(url: String): Boolean {
        val path = extractPath(url).lowercase(Locale.US)
        return path.endsWith(".m2ts") || path.endsWith(".mts")
    }

    /** A Blu-ray folder on the device: the longest playlist's clips, in order. */
    fun resolve(url: String): ResolvedBluraySource? {
        val input = toLocalFile(url) ?: return null
        val location = locateBluray(input)
        if (location == null) {
            if (looksLikeBlurayPath(url) || input.name.contains("bdmv", ignoreCase = true)) {
                Log.w(TAG, "resolve: path is not a supported BDMV entry point: ${input.absolutePath}")
            }
            return null
        }

        val playlists = selectPlaylists(location)
        if (playlists.isEmpty()) {
            Log.w(TAG, "resolve: no .mpls playlists found in ${location.bdmvDir.absolutePath}")
            return null
        }

        val parsed = playlists.mapNotNull { file ->
            try {
                file.inputStream().buffered().use { input ->
                    parseMpls(file.name, DataInputStream(input), file.length())?.let { file to it }
                }
            } catch (error: java.io.IOException) {
                Log.w(TAG, "Failed to read disc playlist: ${error.javaClass.simpleName}")
                null
            }
        }
        val selected = selectMainPlaylist(parsed.map { it.second }) ?: run {
            Log.w(TAG, "resolve: playlist parse failed for all .mpls files in ${location.bdmvDir.absolutePath}")
            return null
        }
        val selectedFile = parsed.first { it.second === selected }.first

        val streamDir = findChildDirectory(location.bdmvDir, "STREAM")
        if (streamDir == null) {
            Log.w(TAG, "resolve: BDMV/STREAM directory not found in ${location.bdmvDir.absolutePath}")
            return null
        }
        val streamLookup = streamDir.listFiles()
            ?.filter { it.isFile }
            ?.associateBy { it.name.lowercase(Locale.US) }
            .orEmpty()

        val missingClipIds = mutableListOf<String>()
        val found = selected.clipIds.withIndex().mapNotNull { (index, clipId) ->
            streamLookup["$clipId.m2ts".lowercase(Locale.US)]?.let { it to selected.itemDurationMs(index) } ?: run {
                missingClipIds += clipId
                null
            }
        }
        val segments = found.map { it.first }
        if (missingClipIds.isNotEmpty()) {
            val preview = missingClipIds.take(8).joinToString(",")
            val suffix = if (missingClipIds.size > 8) ", ..." else ""
            Log.w(TAG, "resolve: missing ${missingClipIds.size} referenced clip(s) in STREAM: $preview$suffix")
        }
        if (segments.isEmpty()) {
            Log.w(TAG, "resolve: selected playlist=${selected.name} resolved zero playable segments")
            return null
        }
        return ResolvedBluraySource(playlistFile = selectedFile, segments = segments, durationsMs = found.map { it.second })
    }

    /**
     * Probes an HTTP stream that failed to parse: a BDAV clip served under another name, or a
     * directory listing of a Blu-ray folder. Blocking; call it off the main thread, and only
     * after a failure, so that working streams never pay for it.
     */
    fun probeHttp(url: String, headers: Map<String, String>, client: OkHttpClient): RemoteLayout? {
        val httpUrl = url.toHttpUrlOrNull() ?: return null
        val head = fetchBytes(client, httpUrl, headers, HTTP_PROBE_BYTES) ?: return null
        if (isBdavPacketPattern(head)) return RemoteLayout.BdavClip
        if (!looksLikeBlurayDirectoryHtml(String(head, Charsets.UTF_8))) return null

        val rootUrl = if (httpUrl.encodedPath.endsWith("/")) httpUrl else httpUrl.newBuilder().addPathSegment("").build()
        val playlistDirUrl = rootUrl.resolve("BDMV/PLAYLIST/") ?: return null
        val listing = fetchBytes(client, playlistDirUrl, headers, HTTP_LISTING_BYTES) ?: return null
        val playlistNames = extractPlaylistNames(String(listing, Charsets.UTF_8))
        if (playlistNames.isEmpty()) {
            Log.w(TAG, "HTTP Blu-ray folder has no .mpls at ${playlistDirUrl.encodedPath}")
            return null
        }
        val selected = selectMainPlaylist(fetchPlaylists(client, playlistDirUrl, headers, playlistNames)) ?: return null

        val streamDirUrl = rootUrl.resolve("BDMV/STREAM/") ?: return null
        val segments = selected.clipIds.withIndex().mapNotNull { (index, clipId) ->
            streamDirUrl.resolve("$clipId.m2ts")?.let { it.toString() to selected.itemDurationMs(index) }
        }
        return segments.takeIf { it.isNotEmpty() }
            ?.let { RemoteLayout.Playlist(selected.name, it.map { s -> s.first }, it.map { s -> s.second }) }
    }

    /**
     * A clip of a Blu-ray folder served over HTTP, `.../BDMV/STREAM/<clip>.m2ts`, whose feature
     * playlist names more clips: the playlist beside it, in `../PLAYLIST/`, that includes this clip.
     * Null when the clip is the whole feature or the folder has no readable playlists. Blocking.
     */
    fun probeClipPlaylist(url: String, headers: Map<String, String>, client: OkHttpClient): RemoteLayout.Playlist? =
        probeDisc(url, headers, client)?.feature

    /**
     * The playlists beside a Blu-ray clip served over HTTP: its feature, as [probeClipPlaylist]
     * finds it, and the disc's titles. Null when the folder has no readable playlists. Blocking.
     */
    fun probeDisc(url: String, headers: Map<String, String>, client: OkHttpClient): DiscProbe? {
        val httpUrl = url.toHttpUrlOrNull() ?: return null
        val match = CLIP_PATH.find(httpUrl.encodedPath) ?: return null
        val (stream, clipId, extension) = match.destructured
        val playlistDir = if (stream == stream.lowercase(Locale.US)) "playlist" else "PLAYLIST"
        val playlistDirUrl = httpUrl.resolve("../$playlistDir/") ?: return null
        val listing = fetchBytes(client, playlistDirUrl, headers, HTTP_LISTING_BYTES) ?: return null
        val names = extractPlaylistNames(String(listing, Charsets.UTF_8)).take(MAX_HTTP_PLAYLISTS)
        if (names.isEmpty()) return null
        val playlists = fetchPlaylists(client, playlistDirUrl, headers, names)
        if (playlists.isEmpty()) return null
        fun remote(playlist: ParsedMpls): RemoteLayout.Playlist {
            val segments = playlist.clipIds.withIndex().mapNotNull { (index, id) ->
                httpUrl.resolve("$id.$extension")?.let { it.toString() to playlist.itemDurationMs(index) }
            }
            return RemoteLayout.Playlist(playlist.name, segments.map { it.first }, segments.map { it.second })
        }
        val main = selectMainPlaylist(playlists.filter { clipId in it.clipIds })
        val feature = main?.takeUnless { playlist -> playlist.clipIds.all { it == clipId } }?.let(::remote)
        if (feature != null) Log.i(TAG, "clip $clipId is part of playlist ${feature.name}: ${feature.segmentUrls.size} clips")
        return DiscProbe(feature = feature, currentTitle = main?.name, titles = selectTitles(playlists).map(::remote))
    }

    /**
     * The titles a disc menu would offer: playlists that are not loops, a minute or longer, one
     * per run of clips, longest first.
     */
    fun selectTitles(playlists: List<ParsedMpls>): List<ParsedMpls> = playlists
        .filter { !it.isLoop() && it.durationMs >= MIN_TITLE_MS }
        .sortedWith(compareByDescending<ParsedMpls> { it.duration90kHz }.thenBy { it.name })
        .distinctBy { it.clipIds to it.durationMs / 1000 }
        .take(MAX_TITLES)

    private fun ParsedMpls.isLoop() = clipIds.groupingBy { it }.eachCount().values.any { it > MAX_CLIP_REPEATS }

    /** A title's audio and subtitle languages, from its first clip's CLPI. Blocking. */
    fun titleLanguages(
        title: RemoteLayout.Playlist,
        headers: Map<String, String>,
        client: OkHttpClient
    ): Pair<List<String>, List<String>> {
        val clip = title.segmentUrls.firstOrNull()?.toHttpUrlOrNull() ?: return emptyList<String>() to emptyList()
        val infoPath = BlurayClipInfo.clipInfoPath(clip.encodedPath) ?: return emptyList<String>() to emptyList()
        val bytes = fetchBytes(client, clip.newBuilder().encodedPath(infoPath).build(), headers, HTTP_MPLS_BYTES)
            ?: return emptyList<String>() to emptyList()
        val languages = BlurayClipInfo.parseLanguages(bytes)
        // Primary audio, then graphics and text subtitles, by their PID ranges.
        fun among(vararg pids: IntRange) =
            languages.filterKeys { pid -> pids.any { pid in it } }.toSortedMap().values.distinct()
        return among(0x1100..0x111F) to among(0x1200..0x12FF, 0x1800..0x181F)
    }

    /**
     * The feature: the longest playlist that is not a loop. Discs carry menu and anti-copy
     * playlists that repeat one short clip for hours; a feature names each clip once or twice.
     */
    fun selectMainPlaylist(playlists: List<ParsedMpls>): ParsedMpls? = playlists
        .filter { !it.isLoop() }
        .maxWithOrNull(compareBy<ParsedMpls> { it.duration90kHz }.thenBy { it.clipIds.size }.thenBy { it.name })

    /** Playlists read a few at a time: a disc can carry hundreds. */
    private fun fetchPlaylists(client: OkHttpClient, dir: HttpUrl, headers: Map<String, String>, names: List<String>): List<ParsedMpls> {
        val pool = Executors.newFixedThreadPool(HTTP_PLAYLIST_THREADS)
        return try {
            names.map { name ->
                pool.submit<ParsedMpls?> {
                    dir.resolve(name)?.let { fetchBytes(client, it, headers, HTTP_MPLS_BYTES) }?.let { parseMpls(name, it) }
                }
            }.mapNotNull { future -> runCatching { future.get(30, TimeUnit.SECONDS) }.getOrNull() }
        } finally {
            pool.shutdownNow()
        }
    }

    /** A sync byte after each 4-byte BDAV header, at a 192-byte stride, three packets running. */
    fun isBdavPacketPattern(bytes: ByteArray): Boolean {
        if (bytes.size < 2 * BDAV_PACKET_SIZE + 5) return false
        return (0..2).all { packet -> (bytes[packet * BDAV_PACKET_SIZE + 4].toInt() and 0xFF) == TS_SYNC_BYTE }
    }

    fun parseMpls(name: String, data: ByteArray): ParsedMpls? =
        DataInputStream(data.inputStream()).use { parseMpls(name, it, data.size.toLong()) }

    // Local playlists can contain large optional extensions. Read only the play item table.
    private fun parseMpls(name: String, input: DataInputStream, length: Long): ParsedMpls? {
        if (length < 32 || input.readInt() != 0x4d504c53) return null // MPLS
        input.readInt() // version
        val start = input.readInt().toLong() and 0xffffffffL
        if (start < 12 || start > length - 10) return null
        input.skipFully(start - 12 + 6)
        val count = input.readUnsignedShort()
        input.skipFully(2)
        var remaining = length - start - 10
        val clipIds = mutableListOf<String>()
        val itemTicks = mutableListOf<Long>()
        var total = 0L
        val header = ByteArray(12)
        for (index in 0 until count) {
            if (remaining < 2) break
            val size = input.readUnsignedShort()
            if (size < 20 || size > remaining - 2) return null
            input.readFully(header)
            val clip = String(header, 0, 5, StandardCharsets.US_ASCII)
            val codec = String(header, 5, 4, StandardCharsets.US_ASCII)
            val first = input.readInt().toLong() and 0xffffffffL
            val last = input.readInt().toLong() and 0xffffffffL
            val ticks = (last - first).coerceAtLeast(0L)
            if (clip.all { it in '0'..'9' } && codec.equals("M2TS", ignoreCase = true)) {
                clipIds += clip
                itemTicks += ticks
            }
            total += ticks
            input.skipFully((size - 20).toLong())
            remaining -= size + 2
        }
        return if (clipIds.isEmpty()) null else ParsedMpls(name, clipIds, total, itemTicks)
    }

    private fun DataInputStream.skipFully(bytes: Long) {
        var left = bytes
        while (left > 0) {
            val skipped = skip(left)
            if (skipped > 0) left -= skipped
            else if (read() == -1) throw EOFException() else left--
        }
    }

    fun looksLikeBlurayDirectoryHtml(content: String): Boolean {
        val lower = content.lowercase(Locale.US)
        return (lower.contains("<html") || lower.contains("<a ")) &&
            lower.contains("bdmv") &&
            (lower.contains("certificate") || lower.contains("playlist"))
    }

    fun extractPlaylistNames(content: String): List<String> =
        Regex("""(?i)(\d{5}\.mpls)""").findAll(content).map { it.groupValues[1] }.distinct().toList()

    private fun fetchBytes(client: OkHttpClient, url: HttpUrl, headers: Map<String, String>, maxBytes: Int): ByteArray? {
        return try {
            val request = Request.Builder().url(url).get().apply {
                headers.forEach { (key, value) ->
                    if (!key.equals("Range", ignoreCase = true)) {
                        runCatching { header(key, value) }
                    }
                }
                header("Range", "bytes=0-${maxBytes - 1}")
            }.build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "HTTP probe failed: code=${response.code} path=${url.encodedPath}")
                    return null
                }
                response.body?.byteStream()?.use { input ->
                    val result = java.io.ByteArrayOutputStream()
                    val chunk = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (result.size() < maxBytes) {
                        val read = input.read(chunk, 0, minOf(chunk.size, maxBytes - result.size()))
                        if (read <= 0) break
                        result.write(chunk, 0, read)
                    }
                    result.toByteArray()
                }
            }
        } catch (error: Exception) {
            Log.w(TAG, "HTTP probe exception for path=${url.encodedPath}: ${error.javaClass.simpleName}: ${error.message}")
            null
        }
    }

    private fun toLocalFile(url: String): File? {
        if (url.isBlank()) return null
        val parsed = runCatching { Uri.parse(url) }.getOrNull()
        val candidate = when {
            parsed == null || parsed.scheme.isNullOrEmpty() -> File(url)
            parsed.scheme.equals("file", ignoreCase = true) -> File(parsed.path ?: return null)
            else -> return null
        }
        if (candidate.exists()) return candidate

        val decodedPath = runCatching { Uri.decode(candidate.path) }.getOrNull().orEmpty()
        if (decodedPath.isNotBlank()) {
            val decoded = File(decodedPath)
            if (decoded.exists()) return decoded
        }
        return null
    }

    private fun locateBluray(input: File): BlurayLocation? {
        if (input.isDirectory) {
            if (input.name.equals("BDMV", ignoreCase = true)) {
                return BlurayLocation(bdmvDir = input, explicitPlaylist = null)
            }
            val bdmv = findChildDirectory(input, "BDMV") ?: return null
            return BlurayLocation(bdmvDir = bdmv, explicitPlaylist = null)
        }

        val parent = input.parentFile ?: return null
        return when {
            input.name.equals("index.bdmv", ignoreCase = true) ||
                input.name.equals("movieobject.bdmv", ignoreCase = true) -> {
                if (parent.name.equals("BDMV", ignoreCase = true)) BlurayLocation(parent, explicitPlaylist = null) else null
            }
            input.extension.equals("mpls", ignoreCase = true) &&
                parent.name.equals("PLAYLIST", ignoreCase = true) &&
                parent.parentFile?.name.equals("BDMV", ignoreCase = true) -> {
                BlurayLocation(parent.parentFile!!, explicitPlaylist = input)
            }
            else -> null
        }
    }

    private fun selectPlaylists(location: BlurayLocation): List<File> {
        location.explicitPlaylist?.let { return listOf(it) }
        val playlistDir = findChildDirectory(location.bdmvDir, "PLAYLIST") ?: return emptyList()
        return playlistDir.listFiles()
            ?.filter { it.isFile && it.extension.equals("mpls", ignoreCase = true) }
            ?.sortedBy { it.name }
            .orEmpty()
    }

    private fun findChildDirectory(parent: File, expectedName: String): File? =
        parent.listFiles()?.firstOrNull { it.isDirectory && it.name.equals(expectedName, ignoreCase = true) }

    private fun extractPath(url: String): String =
        url.substringBefore('#').substringBefore('?').substringAfter("://").let { rest ->
            if ('/' in rest) rest.substring(rest.indexOf('/')) else rest
        }

    private fun looksLikeBlurayPath(url: String): Boolean {
        val path = extractPath(url).lowercase(Locale.US)
        return path.contains("bdmv") || path.endsWith(".mpls") || path.endsWith(".m2ts")
    }
}
