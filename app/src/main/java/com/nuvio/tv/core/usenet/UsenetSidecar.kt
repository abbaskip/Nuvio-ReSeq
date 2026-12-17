package com.nuvio.tv.core.usenet

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Base64
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.Subtitle
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.KeyStore
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.NonCancellable
import java.util.concurrent.ConcurrentHashMap

/** Android bridge for the pinned upstream executable. All control requests stay on loopback.
 * Open, retirement and process shutdown are serialized. HUD reads use their session's endpoint.
 */
internal class UsenetSidecar(private val context: Context) {
    private val mutex = Mutex()
    private val cleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS).callTimeout(150, TimeUnit.SECONDS).build()
    private val diagnostics = http.newBuilder().callTimeout(800, TimeUnit.MILLISECONDS).build()
    private val active = ConcurrentHashMap<String, NativeSession>()
    private val startupReader = Executors.newCachedThreadPool { task ->
        Thread(task, "Usenet sidecar IO").apply { isDaemon = true }
    }
    @Volatile private var process: Process? = null
    @Volatile private var processProfile: String? = null
    private var sampledChild: java.lang.ref.WeakReference<Process>? = null
    private var sampledPid: Int? = null
    private var endpoint: String? = null
    private var token: String? = null
    private var idleStop: Job? = null
    @Volatile private var foreground = true
    private val preparationLock = Any()
    private class Preparation(val owner: Any, val stream: Stream, val season: Int?, val episode: Int?, val settings: UsenetConfiguration) {
        var job: Job? = null
        var resolved: Stream? = null
    }
    private var preparation: Preparation? = null

    fun foreground(visible: Boolean) {
        foreground = visible
        if (!visible) cancelPreparation()
        cleanup.launch {
            mutex.withLock {
                if (active.isNotEmpty()) return@withLock
                if (!foreground) stopProcess()
                else if (UsenetSettings.read(context).prewarmOnLaunch) runCatching { start() }
            }
        }
    }

    fun settingsChanged() {
        cancelPreparation()
        cleanup.launch {
            mutex.withLock {
                if (!UsenetSettings.read(context).cacheNzb) {
                    File(context.cacheDir, "usenet-nzb").listFiles()?.forEach { it.delete() }
                }
                if (active.isEmpty()) scheduleIdleStop()
            }
        }
    }

    fun prepare(owner: Any, stream: Stream, season: Int?, episode: Int?) {
        val settings = UsenetSettings.read(context)
        if (!foreground) return
        synchronized(preparationLock) {
            val old = preparation
            if (old != null && old.owner === owner && old.stream === stream && old.season == season &&
                old.episode == episode && old.settings == settings) return
            cancelPreparation()
            val next = Preparation(owner, stream, season, episode, settings)
            preparation = next
            next.job = cleanup.launch {
                try {
                    mutex.withLock {
                        if (!foreground || active.isNotEmpty()) return@withLock
                        start()
                        if (settings.prefetchResults) next.resolved = open(stream, season, episode)
                        else scheduleIdleStop()
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { /* A user selection retries and reports normal errors. */ }
            }
            cleanup.launch {
                delay(120_000L)
                synchronized(preparationLock) { if (preparation === next) cancelPreparation() }
            }
        }
    }

    fun cancelPreparation(owner: Any? = null) {
        val old = synchronized(preparationLock) {
            val pending = preparation ?: return
            if (owner != null && pending.owner !== owner) return
            preparation = null
            pending.job?.cancel()
            pending
        }
        cleanup.launch { mutex.withLock {
            old.resolved?.url?.let(UsenetPlayback::release)
            old.resolved = null
        } }
    }

    private inner class NativeSession(
        val id: String, override val url: String, val servers: List<String>, val kind: ContentKind,
        val origin: String, val bearer: String
    ) : PlaybackSession {
        private var lastActivity = System.nanoTime()
        private var requests = -1L
        private fun report(): JSONObject? {
            if (active[id] !== this) return null
            val request = Request.Builder().url("$origin/sessions/$id/diagnostics")
                .header("Authorization", "Bearer $bearer").build()
            return runCatching {
                diagnostics.newCall(request).execute().use { response ->
                    if (response.isSuccessful) response.body?.string()?.let(::JSONObject) else null
                }
            }.getOrNull()
        }
        private val providerNames by lazy {
            val stats = UsenetSourceStats.get(context)
            servers.map { endpoint ->
                stats.providerName(endpoint) ?: runCatching { java.net.URI(endpoint).host }.getOrNull()
            }
        }
        override fun transferStats(): UsenetTransferStats? = report()?.let { nativeTransferStats(it, providerNames).copy(engineMemory = engineMemory()) }
        override fun isIdle(): Boolean {
            if (System.nanoTime() - lastActivity < TimeUnit.HOURS.toNanos(2)) return false
            val current = report()?.optJSONObject("store")?.optLong("requests") ?: return false
            if (current == requests) return true
            requests = current
            lastActivity = System.nanoTime()
            return false
        }
        override fun close() { cleanup.launch { mutex.withLock { retire(this@NativeSession) } } }
    }

    private suspend fun retire(session: NativeSession) {
        if (!active.remove(session.id, session)) return
        try {
            withTimeoutOrNull(2000L) { control("/sessions/${session.id}", null, delete = true) }?.let {
                UsenetSourceStats.get(context).providerSession(session.servers, session.kind, it)
            }
        } catch (_: IOException) {
            // The next open reconciles this ID. A second active reader owns the process too.
        } finally {
            scheduleIdleStop()
        }
    }

    private fun scheduleIdleStop() {
        if (active.isNotEmpty()) return
        if (foreground && UsenetSettings.read(context).prewarmOnLaunch) return
        idleStop?.cancel()
        idleStop = cleanup.launch {
            delay(30_000)
            mutex.withLock { if (active.isEmpty()) stopProcess() }
        }
    }

    suspend fun resolve(stream: Stream, season: Int?, episode: Int?): Stream {
        var delivered: Stream? = null
        try {
            return withContext(Dispatchers.IO) {
                val pending = synchronized(preparationLock) {
                    val old = preparation
                    if (old != null && old.stream === stream && old.season == season && old.episode == episode &&
                        old.settings == UsenetSettings.read(context)) old
                    else { cancelPreparation(); null }
                }
                pending?.job?.join()
                mutex.withLock {
                    val cached = synchronized(preparationLock) {
                        if (pending != null && preparation === pending) {
                            preparation = null
                            pending.resolved.also { pending.resolved = null }
                        } else null
                    }
                    (cached?.takeIf { it.url?.let(UsenetPlayback::hasSession) == true } ?: open(stream, season, episode))
                        .also { delivered = it }
                }
            }
        } catch (e: CancellationException) {
            delivered?.url?.let(UsenetPlayback::release)
            throw e
        }
    }

    private suspend fun open(stream: Stream, season: Int?, episode: Int?): Stream {
        val source = requireNotNull(stream.usenet)
        val configuration = UsenetSettings.read(context)
        val kind = if (episode != null) ContentKind.SHOW else ContentKind.MOVIE
        val survivor = UsenetPlayback.reserveSlot()
        // A release on another dispatcher may still have a queued DELETE.
        // Retire it before the new POST so its final provider totals are saved.
        for (old in active.values.toList()) if (old.url != survivor) retire(old)
        try { start() } catch (error: Exception) {
            if (active.isEmpty()) stopProcess()
            throw error
        }
        val origin = requireNotNull(endpoint)
        val headers = stream.behaviorHints?.proxyHeaders?.request.orEmpty().toMutableMap()
        if (headers.keys.none { it.equals(USER_AGENT, true) }) headers[USER_AGENT] = configuration.downloadAgent
        val request = JSONObject().apply {
            put("keepSessionId", active.values.firstOrNull { it.url == survivor }?.id.orEmpty())
            put("cacheScope", "unscoped")
            put("nzbUrl", source.nzbUrl)
            put("servers", JSONArray(source.servers))
            put("reseqFilters", JSONArray(source.filters))
            stream.fileIdx?.let { put("fileIdx", it) }
            season?.let { put("season", it) }
            episode?.let { put("episode", it) }
            put("headers", JSONObject(headers as Map<*, *>))
            put("config", JSONObject().apply {
                put("profile", configuration.profile)
                put("readAhead", configuration.readAhead)
                put("maxConnections", configuration.maxConnections)
                put("fastMkvStartup", configuration.fastMkvStartup)
                put("fastNzbFetch", configuration.fastNzbFetch)
                put("cacheNzb", configuration.cacheNzb)
                put("allowPrivateNetwork", if (stream.isDirectUsenet) configuration.allowPrivateNetwork
                    else source.allowPrivateNetwork ?: true)
                put("holeFilling", configuration.holeFilling)
                put("maxMissingArticles", configuration.maxMissingArticles)
                put("maxConsecutiveMissing", configuration.maxConsecutiveMissing)
            })
        }
        var openedId: String? = null
        try {
            val result = JSONObject(control("/sessions", request))
            val id = result.getString("id")
            require(id.matches(Regex("[0-9a-f]{48}")))
            openedId = id
            val path = result.getString("path")
            require(path.startsWith("/stream/$id/"))
            val url = UsenetEngineUrls.stream(origin, id, path)
            val items = result.optJSONArray("subtitles") ?: JSONArray()
            val subtitles = (0 until items.length()).map { index ->
                val item = items.getJSONObject(index)
                val track = item.getString("id")
                require(track.toIntOrNull() != null)
                Subtitle("usenet-$id-$track", "$origin/subtitle/$id/$track/${Uri.encode(item.getString("filename"))}",
                    item.optString("lang", "und"), stream.addonName, stream.addonLogo, isStreamProvided = true)
            }
            val hints = stream.behaviorHints ?: com.nuvio.tv.domain.model.StreamBehaviorHints(null, null, null, null)
            val resolved = stream.copy(url = url, usenet = null, subtitles = stream.subtitles + subtitles,
                behaviorHints = hints.copy(filename = result.getString("filename"), videoSize = result.getLong("size"), proxyHeaders = null))
            val lookup = result.optJSONObject("startup")?.optJSONObject("nzbCache")?.optString("lookup")
            if (stream.isDirectUsenet && lookup in setOf("miss", "disabled")) runCatching {
                UsenetSourceStats.get(context).grabbed(source.nzbUrl)
            }
            coroutineContext.ensureActive()
            val session = NativeSession(id, url, source.servers, kind, origin, requireNotNull(token))
            active[id] = session
            UsenetPlayback.register(session, stream)
            openedId = null
            return resolved
        } catch (failure: UsenetPreparationException) {
            if (stream.isDirectUsenet) runCatching {
                val stats = UsenetSourceStats.get(context)
                failure.providers?.let { stats.providerSession(source.servers, kind, it, refused = true, failure = failure.failure) }
                if (failure.failure in UnplayableReleases.KINDS) {
                    UnplayableReleases.get(context).record(stream, failure.failure)
                    stats.unavailable(source.nzbUrl)
                }
            }
            throw failure
        } finally {
            openedId?.let { id -> withContext(NonCancellable) {
                runCatching { withTimeoutOrNull(2000L) { control("/sessions/$id", null, delete = true) } }
            } }
            scheduleIdleStop()
        }
    }
    private fun start() {
        idleStop?.cancel(); idleStop = null
        val cfg = UsenetSettings.read(context)
        // A settings change must not restart the engine underneath the playing
        // source while its replacement is still being prepared. Apply the new
        // runtime memory target once no session owns this process.
        if (process?.let(::isRunning) == true && endpoint != null &&
            (processProfile == cfg.profile || active.isNotEmpty())) {
            return
        }
        stopProcess()
        val binary = File(context.applicationInfo.nativeLibraryDir, "libnuvio_usenet.so")
        if (!binary.canExecute()) throw UsenetPreparationException(context.getString(R.string.usenet_engine_missing), UsenetPreparationException.Scope.ENGINE)
        val secret = ByteArray(32).also { SecureRandom().nextBytes(it) }
            .joinToString("") { "%02x".format(it) }
        // Go defaults to MADV_FREE on Android (MADV_DONTNEED only for GOOS=linux),
        // so memory the engine returns after a session stays in its RSS until the
        // kernel is under pressure. GODEBUG is read before main, hence set here.
        val child = ProcessBuilder(binary.absolutePath)
            .apply { environment()["GODEBUG"] = "madvdontneed=1" }
            .start()
        process = child
        processProfile = cfg.profile
        startupReader.execute { drainQuietly(child.errorStream) }
        val bootstrap = JSONObject().apply {
            put("token", secret)
            put("nzbCacheDir", File(context.cacheDir, "usenet-nzb").absolutePath)
            put("memoryMiB", memoryTargetMiB(cfg.profile))
            // Go cannot consistently locate Android's APEX trust store across
            // OS versions. Export the system trust manager's public CA certs.
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            tmf.init(null as KeyStore?)
            val certs = (tmf.trustManagers.first { it is X509TrustManager } as X509TrustManager).acceptedIssuers
            put("certificates", JSONArray(certs.map { cert ->
                "-----BEGIN CERTIFICATE-----\n" + Base64.encodeToString(cert.encoded, Base64.NO_WRAP) + "\n-----END CERTIFICATE-----\n"
            }))
        }
        // Keep stdin open until stopLocked. Parent death closes the pipe and
        // causes the Go process to terminate even if onCleared never ran.
        child.outputStream.write((bootstrap.toString() + "\n").toByteArray())
        child.outputStream.flush()
        val ready = startupReader.submit<String> { child.inputStream.bufferedReader().readLine() ?: throw IOException("Usenet engine exited before startup") }
        try {
            val record = JSONObject(ready.get(15, TimeUnit.SECONDS))
            require(record.getInt("protocol") == 1)
            val port = record.getInt("port"); require(port in 1..65535)
            endpoint = "http://127.0.0.1:$port"; token = secret
            UsenetEngineUrls.remember(port)
        } catch (e: Exception) { ready.cancel(true); stopProcess(); throw UsenetPreparationException(context.getString(R.string.usenet_engine_start_failed), UsenetPreparationException.Scope.ENGINE) }
    }

    private suspend fun control(path: String, payload: JSONObject?, delete: Boolean = false): String {
        val request = Request.Builder().url("$endpoint$path").header("Authorization", "Bearer $token")
        if (delete) request.delete() else request.post(payload.toString().toRequestBody("application/json".toMediaType()))
        val call = http.newCall(request.build())
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) { if (continuation.isActive) continuation.resumeWithException(UsenetPreparationException(context.getString(R.string.usenet_engine_connection_failed), UsenetPreparationException.Scope.ENGINE)) }
                override fun onResponse(call: Call, response: Response) {
                    try { response.use {
                        val text = it.body?.string().orEmpty()
                        if (!continuation.isActive) return
                        if (it.isSuccessful) continuation.resume(text)
                        else {
                            val failure = it.header("X-Usenet-Failure")
                            val scope = when (failure) {
                                "configuration" -> UsenetPreparationException.Scope.ENGINE
                                "provider" -> UsenetPreparationException.Scope.PROVIDER
                                // Busy can be the previous cancelled open still
                                // unwinding; it is not a permanent engine failure.
                                else -> UsenetPreparationException.Scope.SOURCE
                            }
                            continuation.resumeWithException(UsenetPreparationException(text.take(240).ifBlank { context.getString(R.string.usenet_engine_http_error, it.code) }, scope, failure,
                                providers = it.header("X-Usenet-Providers")))
                        }
                    } } catch (e: IOException) {
                        if (continuation.isActive) continuation.resumeWithException(IOException(context.getString(R.string.usenet_engine_interrupted)))
                    }
                }
            })
        }
    }

    private fun stopProcess() {
        idleStop?.cancel(); idleStop = null
        val child = process
        process = null; processProfile = null; endpoint = null; token = null
        if (child != null) {
            runCatching { child.outputStream.close() }
            // Process.isAlive / timed waitFor / destroyForcibly require API 26;
            // Nuvio also supports API 24 and 25 TVs. Android destroy sends SIGKILL.
            runCatching {
                val deadline = SystemClock.elapsedRealtime() + 2000
                while (isRunning(child) && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(20)
                if (isRunning(child)) child.destroy()
            }
            runCatching { child.inputStream.close() }; runCatching { child.errorStream.close() }
        }
    }

    // Only the stats sampler asks for RSS. Resolve the app's own child once per engine lifetime.
    @Synchronized private fun engineMemory(): UsenetEngineMemory? {
        val child = process ?: return null
        val profile = processProfile ?: return null
        if (!isRunning(child)) return null
        if (sampledChild?.get() !== child) {
            sampledChild = java.lang.ref.WeakReference(child)
            sampledPid = File("/proc").list()?.asSequence()?.mapNotNull(String::toIntOrNull)?.firstOrNull { pid ->
                runCatching {
                    val base = File("/proc/$pid")
                    File(base, "cmdline").readText().substringBefore('\u0000').substringAfterLast('/') == "libnuvio_usenet.so" &&
                        File(base, "status").useLines { lines -> lines.any {
                            it.startsWith("PPid:") && it.substringAfter(':').trim().toIntOrNull() == android.os.Process.myPid()
                        } }
                }.getOrDefault(false)
            }
        }
        val pid = sampledPid ?: return null
        val rss = runCatching { parseVmRssKb(File("/proc/$pid/status").readText()) }.getOrNull() ?: return null
        if (process !== child || !isRunning(child)) return null
        return UsenetEngineMemory(rss / 1024, memoryTargetMiB(profile), profile)
    }

    companion object {
        internal fun memoryTargetMiB(profile: String): Int = when (profile) {
            "low-memory" -> 96
            "throughput" -> 224
            else -> 144
        }

        internal fun parseVmRssKb(status: String): Long? = status.lineSequence()
            .firstOrNull { it.startsWith("VmRSS:") }
            ?.removePrefix("VmRSS:")?.trim()?.removeSuffix("kB")?.trim()?.toLongOrNull()
        private fun isRunning(child: Process): Boolean = try { child.exitValue(); false } catch (_: IllegalThreadStateException) { true }
        internal fun drainQuietly(input: InputStream) {
            try {
                input.use { val bytes = ByteArray(4096); while (it.read(bytes) >= 0) Unit }
            } catch (_: IOException) {
            }
        }
    }
}

internal data class UsenetEngineMemory(val rssMiB: Long, val targetMiB: Int, val profile: String)
