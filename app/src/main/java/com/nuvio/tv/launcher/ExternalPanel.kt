package com.nuvio.tv.launcher

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.tracking.*
import com.nuvio.tv.data.repository.TrackingAddonPermissions
import com.nuvio.tv.data.repository.hasTrackingConsent
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.ui.screens.settings.*
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class ExternalPanelModel @Inject constructor(val profiles: ProfileManager, val registry: TrackingProviderRegistry,
    val tracking: ExternalTracking, permissions: TrackingAddonPermissions, addons: AddonRepository) : ViewModel() {
    val grants = permissions.activeGrants
    val installed = addons.getInstalledAddons()
}

@Composable internal fun ExternalPanel(vm: ExternalPanelModel = hiltViewModel()) {
    var open by remember { mutableStateOf(false) }
    val c = LocalContext.current
    val p by vm.profiles.activeProfileId.collectAsStateWithLifecycle()
    val profile = vm.profiles.activeProfile?.name.orEmpty()
    SettingsActionRow("External apps", "Optional viewing history for $profile on this TV", onClick = { open = true })
    if (!open) return
    val grants by vm.grants.collectAsStateWithLifecycle(emptySet())
    val addons by vm.installed.collectAsStateWithLifecycle(emptyList())
    val results by vm.tracking.results.collectAsStateWithLifecycle()
    val apps = rememberApps(true,false)
    var revision by remember { mutableIntStateOf(0) }
    val approved = addons.filter { it.enabled && it.hasTrackingConsent(grants) }.joinToString { it.displayName }
    AlertDialog(onDismissRequest = { open = false }, title = { Text("External apps · $profile") }, text = {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                MediaAccess()
                Text("Reports verified viewing to local history, Nuvio Sync when enabled and approved add-ons · " + approved.ifEmpty { "None" })
                Text("Your streaming account may use another profile. Only enable apps watched by $profile.")
                val ask = remember(revision,p) { c.flag("ask.$p") }
                TextButton({ c.flagSet("ask.$p",!ask); revision++ }) {
                    Text("Ask who is watching · " + if (ask) "On" else "Off")
                }
            }
            items(VideoApp.entries.filter { service -> apps.apps.any { it.pkg == service.pkg } }) { service ->
                val pkg = service.pkg
                val key = "track.$p.$pkg"
                val active = remember(revision,key) { c.flag(key) }
                TextButton({ c.flagSet(key,!active); revision++ }) { Text(service.title + if (active) " · On" else " · Off") }
                if (active) {
                    TextButton({
                        val edit = c.tvPrefs.edit()
                        vm.registry.providers().forEach { edit.remove("mode.$p.$pkg.${it.descriptor.id.storageId}") }
                        edit.apply()
                        revision++
                    }) { Text("Use all eligible trackers") }
                    vm.registry.providers().forEach { provider ->
                        val signedIn by provider.isAuthenticated.collectAsStateWithLifecycle()
                        val id = provider.descriptor.id
                        val mode = c.mode(p,pkg,id)
                        TextButton({
                            val next = ExternalMode.entries[(mode.ordinal + 1) % ExternalMode.entries.size]
                            c.tvPrefs.edit().putString("mode.$p.$pkg.${id.storageId}",next.name).apply()
                            revision++
                        }, enabled = signedIn) {
                            Text(listOfNotNull(provider.descriptor.displayName, if (signedIn) mode.label else "Disconnected",
                                results["$p.$pkg.${id.storageId}"]).joinToString(" · "))
                        }
                        if (signedIn && mode == ExternalMode.REPORT && c.tvPrefs.all.keys.any { it.startsWith("pending.view.") }) {
                            TextButton({ vm.tracking.retry(p,pkg,id) }) { Text("Check ${provider.descriptor.displayName} history and retry pending watches") }
                        }
                    }
                }
            }
            if (apps.apps.none { tile -> VideoApp.entries.any { it.pkg == tile.pkg } }) item { Text("No supported streaming apps found on this TV.") }
        }
    }, confirmButton = { TextButton({ open = false }) { Text("Done") } })
}

@Composable internal fun ConfirmExternal(vm: ExternalPanelModel = hiltViewModel(), picker: Boolean = false) {
    androidx.lifecycle.compose.LifecycleResumeEffect(vm) {
        vm.tracking.reviewOnReturn()
        onPauseOrDispose {}
    }
    val pending by vm.tracking.confirm.collectAsStateWithLifecycle()
    val prompt = pending ?: return
    if (!vm.tracking.canReview(prompt)) return
    val request = prompt.intended
    val activeProfile by vm.profiles.activeProfileId.collectAsStateWithLifecycle()
    if (request.profile != activeProfile || !LocalContext.current.flag("track.${request.profile}.${request.pkg}")) return
    var row by remember(request) { mutableStateOf(request.row) }
    var expanded by remember(request) { mutableStateOf(picker) }
    if (!expanded) TextButton({ expanded = true }) { Text("Confirm viewing · ${row.name}") }
    if (expanded) AlertDialog(onDismissRequest = { expanded = false },
        title = { Text("Was this ${vm.profiles.activeProfile?.name}?") }, text = { Column {
            Text(listOfNotNull(row.name,row.episodeTitle).joinToString(" · "))
            Text(prompt.reported ?: if (request.row.duration > 0) "Playback identified by the app" else
                "Playback unverified. Only mark this watched if you finished it.")
            if (row.episode != null) {
                Text("Season ${row.season} · Episode ${row.episode}")
                if (row.tvdbContext == null && row.season != null && row.tvdbEpisodeId == null && row.tvdbEpisodeIds.isNullOrEmpty()) {
                    Row {
                        for (delta in listOf(-1,1)) {
                            TextButton({ row = row.reviewEpisode(row.season!! + delta, 1) }) {
                                Text(if (delta < 0) "Season −" else "Season +")
                            }
                        }
                    }
                    Row {
                        for (delta in listOf(-1,1)) {
                            TextButton({ row = row.reviewEpisode(row.season!!, row.episode!! + delta) }) {
                                Text(if (delta < 0) "Episode −" else "Episode +")
                            }
                        }
                    }
                }
            }
            if (request.row.duration > 0 && row == request.row) TextButton({ vm.tracking.decide(prompt,false,row) }) { Text("Yes, track playback") }
        } }, confirmButton = { TextButton({ vm.tracking.decide(prompt,true,row) },
            enabled = row.tvdbContext?.permitsTracking(row.duration) != false) { Text("Mark watched") } },
        dismissButton = { TextButton({ vm.tracking.decide(prompt,false,null) }) { Text("Discard") } })
}

@Composable internal fun ResumeProvider(row: WatchProgress, p: Int, dismiss: () -> Unit, other: () -> Unit) {
    val c = LocalContext.current
    val offer = ProviderLinks.resume(c,p,row) ?: return
    val vm: ExternalPanelModel = hiltViewModel()
    AlertDialog(onDismissRequest = dismiss, title = { Text(row.name) },
        text = { Text(if (row.episode == null) "The app chooses the resume position."
            else "Check S${row.season} E${row.episode} in the app. The app chooses the resume position.") },
        confirmButton = { TextButton({
            val pkg = offer.first.pkg
            if (c.openTv(Intent(Intent.ACTION_VIEW,Uri.parse(offer.second)).setPackage(pkg))) {
                vm.tracking.launched(p,pkg,row.copy(duration = 0, position = 0))
                dismiss()
            } else other()
        }) { Text("Continue in ${offer.first.title}") } },
        dismissButton = { TextButton(other) { Text("Other sources") } })
}
