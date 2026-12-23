package com.nuvio.tv.launcher

import android.content.Context
import android.os.SystemClock
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.playbackqueue.ConnectEnrollment
import com.nuvio.tv.core.playbackqueue.ConnectPairing
import com.nuvio.tv.core.player.ExternalPlaybackTracker
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.tracking.*
import com.nuvio.tv.data.repository.*
import com.nuvio.tv.data.tvdb.TvdbTrackingResolver
import com.nuvio.tv.domain.model.*
import com.nuvio.tv.domain.repository.WatchProgressRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal fun Context.mode(profile: Int, pkg: String, id: TrackingProviderId) =
    ExternalMode.entries.firstOrNull { it.name == tvPrefs.getString("mode.$profile.$pkg.${id.storageId}",null) }
        ?: ExternalMode.REPORT

internal data class Sample(val pkg: String, val mediaId: String?, val label: String, val ad: Boolean,
    val position: Long, val duration: Long, val playing: Boolean, val at: Long = SystemClock.elapsedRealtime(), val fresh: Boolean = true)

internal data class ConfirmViewing(val intended: Intended, val owner: AuthState, val reported: String? = null)

private const val REVIEW_WINDOW = 4 * 60 * 60_000L
internal fun WatchProgress.reviewEpisode(s: Int, e: Int): WatchProgress {
    if (season == null || episode == null || tvdbContext != null || tvdbEpisodeId != null ||
        !tvdbEpisodeIds.isNullOrEmpty() || s !in 0..999 || e !in 1..99999) return this
    // Do not copy another episode's provider IDs, history or position into a correction.
    return WatchProgress(contentId, contentType, name, poster, backdrop, logo, "$contentId:$s:$e",
        s, e, null, 0, 0, lastWatched)
}
private class Viewing(val owner: AuthState, val profile: Int, val pkg: String, val row: WatchProgress,
    val accounts: Map<TrackingProviderId,String>, val threshold: Double) {
    val clock = ViewingClock()
    var playing: Boolean? = null
    var saved = 0L
    var completed = false
    var refreshed = false
}

@Singleton
class ExternalTracking @Inject constructor(
    @ApplicationContext private val c: Context,
    private val profiles: ProfileManager, private val auth: AuthManager,
    private val enrollment: ConnectEnrollment, private val legacy: ExternalPlaybackTracker,
    private val repository: WatchProgressRepository, private val registry: TrackingProviderRegistry,
    private val writers: TrackingHistoryWriterRegistry,
    private val progress: TrackingProgressProviderRegistry, private val scrobbles: TrackingScrobbleCoordinator,
    private val tvdb: TvdbTrackingResolver, private val addons: AddonEventDispatcher,
    private val settings: com.nuvio.tv.data.local.TraktSettingsDataStore
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private var viewing: Viewing? = null
    internal val confirm = MutableStateFlow<ConfirmViewing?>(null)
    internal val results = MutableStateFlow<Map<String,String>>(emptyMap())
    private fun eligible(p: Int, pkg: String) = TvSessions.connected.value && !legacy.isTracking &&
        enrollment.unlockedProfile() == p && profiles.activeProfileId.value == p &&
        sourceApp(pkg) != null && c.flag("track.$p.$pkg") && c.sourceVisible(p,pkg) &&
        auth.authState.value !is AuthState.Loading

    @Volatile private var pendingLaunch: ConfirmViewing? = null

    internal fun launched(profile: Int, pkg: String, row: WatchProgress) {
        confirm.value = null
        pendingLaunch = if (eligible(profile,pkg)) ConfirmViewing(
            Intended(profile,pkg,row,SystemClock.elapsedRealtime()),auth.authState.value) else null
    }

    internal fun canReview(prompt: ConfirmViewing): Boolean = with(prompt.intended) {
        SystemClock.elapsedRealtime() - at in 0..REVIEW_WINDOW && prompt.owner == auth.authState.value &&
            eligible(profile,pkg)
    }

    internal fun reviewOnReturn() {
        val prompt = confirm.value ?: pendingLaunch ?: return
        if (canReview(prompt)) confirm.compareAndSet(null,prompt)
        else {
            confirm.compareAndSet(prompt,null)
            pendingLaunch = null
        }
    }

    internal fun reset() {
        scope.launch { lock.withLock { viewing = null } }
    }

    internal fun sample(s: Sample): Job? {
        val p = enrollment.unlockedProfile()
        if (p == null || !eligible(p,s.pkg)) {
            reset()
            return null
        }
        val owner = auth.authState.value
        return scope.launch {
            lock.withLock {
                if (owner != auth.authState.value || !eligible(p,s.pkg)) return@withLock
                runCatching { process(p,owner,s) }.onFailure { viewing = null }
            }
        }
    }

    private suspend fun session(p: Int, owner: AuthState, pkg: String, row: WatchProgress): Viewing {
        val accounts = registry.connectedProviderIds().mapNotNull { id ->
            runCatching { progress.provider(id)?.pauseRemovalAccount() }.getOrNull()?.let { id to it }
        }.toMap()
        val source = settings.resolvedWatchProgressSource(p).first().providerId
        val threshold = runCatching { source?.let { progress.provider(it)?.completionThresholdPercent(null) } }.getOrNull()
        return Viewing(owner,p,pkg,row,accounts,threshold?.coerceIn(50.0,100.0) ?: 90.0)
    }

    private suspend fun process(p: Int, owner: AuthState, s: Sample) {
        val pending = pendingLaunch?.takeIf { it.owner == owner && it.intended.pkg == s.pkg &&
            it.intended.profile == p && s.at - it.intended.at in 0..REVIEW_WINDOW }
        // The short correlation window can supply metadata. A longer review window
        // only allows an explicit decision and cannot create playback or completion.
        val launch = pending?.intended?.takeIf { s.at - it.at <= 120_000 }
        val active = viewing?.takeIf { it.profile == p && it.owner == owner && it.pkg == s.pkg &&
            it.row.duration == s.duration && pending == null }
        // Ads interrupt observation. Preserve the binding so the same programme can
        // resume after the break, but never carry the clock across it.
        if (s.ad) {
            viewing?.clock?.interrupt()
            return
        }
        val candidate = active?.row ?: launch?.row?.takeIf { s.playing && s.fresh }
        val id = verifiedExternalTitle(s.mediaId, s.label, s.duration, s.ad, null, sourceApp(s.pkg) != null)
            ?: candidate?.let {
                launchedExternalTitle(it.videoId, it.name, s.mediaId, s.label, s.duration, s.ad)
            }
        if (pending != null && id != null && id.videoId != pending.intended.row.videoId) {
            viewing = null
            val row = pending.intended.row
            if (s.playing && id.id == row.contentId && id.season != null && id.episode != null && row.episode != null) {
                val corrected = row.reviewEpisode(id.season,id.episode)
                confirm.value = pending.copy(intended = pending.intended.copy(row = corrected),
                    reported = "App reported S${id.season} E${id.episode} · Check before saving")
            } else if (s.playing) {
                // A different title is not evidence of watching the requested one.
                confirm.value = null
                pendingLaunch = null
            }
            return
        }
        if (id == null || s.position !in 0..s.duration ||
            (id.episode == null && launch == null && s.mediaId?.startsWith("movie:") != true && active?.row?.contentId != id.id)) {
            viewing = null
            if (pending != null && s.playing && s.duration >= 300_000 && s.label.isNotBlank()) {
                confirm.compareAndSet(null,pending.copy(reported = "App reported · " + s.label.take(100)))
            }
            return
        }
        val current = active?.takeIf { it.row.videoId == id.videoId }
        if (current == null && !s.playing) return
        val row = current?.row ?: launch?.row ?: WatchProgress(id.id, if (id.episode == null) "movie" else "series",
            s.label, null, null, null, id.videoId, id.season, id.episode, null, 0, s.duration, System.currentTimeMillis())
        if (row.tvdbContext == null && (row.season != id.season || row.episode != id.episode) || row.tvdbContext?.permitsTracking(s.duration) == false ||
            (row.tvdbContext == null && id.episode != null && tvdb.isSelected(p,row.contentId))) return
        if (c.flag("ask.$p") && current == null) {
            if (confirm.value?.intended?.row?.videoId != row.videoId) {
                confirm.value = ConfirmViewing(Intended(p,s.pkg,row.copy(duration = s.duration),s.at),owner)
            }
            return
        }
        val v = current ?: session(p,owner,s.pkg,row.copy(duration = s.duration)).also {
            viewing = it
            confirm.value = null
            pendingLaunch = null
        }
        if (v.completed || !valid(v)) return
        val complete = v.clock.advance(s.position,s.duration,s.playing,s.at,v.threshold)
        if (complete && s.fresh) { complete(v); return }
        // A seek or first sample above the boundary must never create a completed local row or provider event.
        val percent = s.position * 100.0 / s.duration
        if (percent >= minOf(v.threshold,90.0)) return
        val update = v.row.copy(position = s.position,progressPercent = null,lastWatched = System.currentTimeMillis())
        val changed = v.playing != s.playing
        if (changed || s.at - v.saved >= 15_000) {
            v.saved = s.at
            // Nuvio Sync is independent of the external tracker selection.
            if (s.position > 0 && valid(v)) repository.saveProgress(update, p, syncRemote = true)
        }
        if (changed && valid(v)) {
            v.playing = s.playing
            val action = if (s.playing) TrackingScrobbleAction.START else TrackingScrobbleAction.PAUSE
            val selection = destinations(v)
            withContext(selection) {
                if (!valid(v)) return@withContext
                val event = TrackingScrobbleEvent(update.toTrackingHistoryItem(update.lastWatched).media,
                    percent, allowCompletion = false, hasPlaybackSession = true)
                scrobbles.scrobble(action,event).forEach { result(v,it.providerId,"Progress failed") }
                if (valid(v) && update.tvdbContext == null) addons.player(AddonPlayerEventTarget(update.contentType,update.videoId),
                    if (s.playing) AddonPlayerAction.START else AddonPlayerAction.PAUSE, s.position,s.duration,p)
            }
            if (!v.refreshed || !s.playing) refresh(v)
        }
    }

    private fun valid(v: Viewing) = v.owner == auth.authState.value && eligible(v.profile,v.pkg)
    private suspend fun sameAccount(v: Viewing,id: TrackingProviderId) = valid(v) && registry.isAuthenticated(id) &&
        v.accounts[id] != null && runCatching { progress.provider(id)?.pauseRemovalAccount() }.getOrNull() == v.accounts[id]
    private fun result(v: Viewing,id: TrackingProviderId,message: String) {
        results.update { it + ("${v.profile}.${v.pkg}.${id.storageId}" to message) }
    }
    private fun refresh(v: Viewing) {
        v.refreshed = true
        v.accounts.keys.forEach { id ->
            if (c.mode(v.profile,v.pkg,id) == ExternalMode.IMPORT) scope.launch {
                if (sameAccount(v,id) && c.mode(v.profile,v.pkg,id) == ExternalMode.IMPORT) {
                    runCatching { progress.provider(id)?.refreshForContinueWatching(TrackingRefreshIntent.INVALIDATED) }
                        .onSuccess { result(v,id,"Refreshed") }.onFailure { result(v,id,"Refresh failed") }
                }
            }
        }
    }

    private fun receipt(v: Viewing,id: TrackingProviderId?) = "view." + ConnectPairing.digest(
        (v.owner as? AuthState.FullAccount)?.userId.orEmpty(), v.profile.toString(), v.row.storageKey,
        id?.storageId.orEmpty(), v.accounts[id].orEmpty(), v.pkg)

    private fun recent(key: String) = System.currentTimeMillis() - c.tvPrefs.getLong(key,0) in 0..(30 * 60_000L)
    private fun pendingKey(v: Viewing,id: TrackingProviderId) = "pending." + receipt(v,id)
    private fun clearPending(v: Viewing,id: TrackingProviderId) {
        c.tvPrefs.edit().remove(pendingKey(v,id)).putLong(receipt(v,id),System.currentTimeMillis()).commit()
        result(v,id,"Watched")
    }

    // A retry is deliberately user-initiated. Recheck the precise account, permissions and
    // provider history. A partial split/combined result cannot safely be replayed in bulk.
    internal fun retry(p: Int,pkg: String,id: TrackingProviderId) {
        scope.launch { lock.withLock {
            if (!eligible(p,pkg) || c.mode(p,pkg,id) != ExternalMode.REPORT) return@withLock
            val owner = auth.authState.value
            val provider = progress.provider(id) ?: return@withLock
            val writer = writers.writer(id) ?: return@withLock
            val entries = c.tvPrefs.all.filterKeys { it.startsWith("pending.view.") }
            for ((key,value) in entries) {
                val row = runCatching { com.google.gson.Gson().fromJson(value as String,WatchProgress::class.java) }.getOrNull() ?: continue
                val v = session(p,owner,pkg,row)
                if (key != pendingKey(v,id) || !sameAccount(v,id)) continue
                runCatching {
                    provider.refreshForContinueWatching(TrackingRefreshIntent.USER_INITIATED)
                    val item = row.toTrackingHistoryItem(row.lastWatched)
                    val target = tvdb.resolveAll(p,id,item.media,completed = true)?.singleOrNull() ?: error("Check mapped history")
                    val baseline = if (target.episode != null) {
                        val watch = provider.watchBaseline(target)
                        if (!watch.known) error("Unknown prior watch")
                        watch.watchedAt
                    } else {
                        val times = provider.movieCompletionTimes(p).first()
                        if (row.contentId in times && times[row.contentId] == null) error("Unknown watch date")
                        times[row.contentId]
                    }
                    if (!sameAccount(v,id) || c.mode(p,pkg,id) != ExternalMode.REPORT) return@withLock
                    if (baseline == null || baseline < row.lastWatched - 120_000) {
                        check(writer.addToHistory(p,listOf(item.copy(media = target))).isComplete)
                    }
                    clearPending(v,id)
                }.onFailure { result(v,id,"Check history before retrying") }
            }
        } }
    }

    private fun destinations(v: Viewing, history: Boolean = false) = ExternalDestinations(
        v.accounts.keys.filterTo(mutableSetOf()) { id ->
            c.mode(v.profile,v.pkg,id) == ExternalMode.REPORT && (!history || !recent(receipt(v,id)))
        }, { id -> sameAccount(v,id) && c.mode(v.profile,v.pkg,id) == ExternalMode.REPORT },
        { id, ok ->
            if (ok) clearPending(v,id)
            result(v,id, if (ok) "Watched" else "Unconfirmed")
        })

    private suspend fun complete(v: Viewing) {
        if (!valid(v) || v.completed || recent(receipt(v,null))) return
        v.completed = true
        val selection = destinations(v,true)
        val row = v.row.copy(lastWatched = System.currentTimeMillis())
        withContext(selection) {
            if (!valid(v)) return@withContext
            val journal = c.tvPrefs.edit().putLong(receipt(v,null),row.lastWatched)
            selection.reports.forEach { id ->
                journal.putString(pendingKey(v,id),com.google.gson.Gson().toJson(row))
                result(v,id,"Awaiting confirmation")
            }
            if (!journal.commit()) return@withContext
            repository.markAsCompleted(row,v.profile,true)
            if (valid(v) && row.tvdbContext == null) addons.player(AddonPlayerEventTarget(row.contentType,row.videoId),
                AddonPlayerAction.STOP,row.duration,row.duration,v.profile)
            refresh(v)
        }
    }

    internal fun decide(prompt: ConfirmViewing, watched: Boolean, row: WatchProgress?) {
        if (!confirm.compareAndSet(prompt,null)) return
        pendingLaunch = null
        val request = prompt.intended
        if (row == null) return
        scope.launch { lock.withLock {
            if (!canReview(prompt) || row.tvdbContext?.permitsTracking(row.duration) == false ||
                (row.tvdbContext == null && row.episode != null && tvdb.isSelected(request.profile,row.contentId))) return@withLock
            val v = session(request.profile,prompt.owner,request.pkg,row)
            if (watched) complete(v) else viewing = v
        } }
    }
}
