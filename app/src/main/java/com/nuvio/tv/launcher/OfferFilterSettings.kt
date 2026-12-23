package com.nuvio.tv.launcher

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.settings.SettingsActionRow
import com.nuvio.tv.ui.screens.settings.SettingsToggleRow

@Composable
internal fun OfferFilterSettings(vm: StreamingAppsSettings = hiltViewModel()) {
    val context = LocalContext.current
    val profile by vm.activeProfileId.collectAsStateWithLifecycle()
    var open by remember(profile) { mutableStateOf(false) }
    var filters by remember(profile) { mutableStateOf(context.offerFilters(profile)) }
    fun update(value: OfferFilters) {
        filters = value
        context.saveOfferFilters(profile,value)
    }
    val tv = remember(context) {
        context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)
    }
    val apps = if (tv && open) context.visibleSourceApps(profile, rememberApps(true, false).apps) else emptyList()
    val known = remember(profile, open) { context.subscriptionChoices(profile, filters.subscriptions) }
    val services = if (tv) installedSubscriptions(apps, known) else known
    val count = if (tv && open) services.count { it in filters.subscriptions } else filters.subscriptions.size
    val summary = buildList {
        if (filters.hidePaid) add(if (filters.allowMixed) "Hide paid-only offers" else "Hide rentals and purchases")
        if (filters.onlyMine && tv) add("Only my subscriptions")
        else if (filters.onlyMine) add(when (count) {
            0 -> "Choose your subscriptions"
            1 -> filters.subscriptions.single()
            else -> "$count subscriptions"
        })
    }.joinToString(" · ")
    SettingsActionRow("Streaming app filters", summary.ifBlank {
        if (tv) "Choose which installed apps appear in Sources and filter offers"
        else "Hide rentals and purchases or choose your subscriptions"
    },
        onClick = { open = true })
    if (!open) return
    NuvioDialog(onDismiss = { open = false }, title = "Streaming app filters",
        width = 650.dp, usePlatformDefaultWidth = false, contentSpacing = 8.dp) {
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item("paid") {
                SettingsToggleRow("Hide rentals and purchases",
                    "Keep free and subscription offers. Hide pay-per-view and unknown prices too.",
                    filters.hidePaid, { update(filters.copy(hidePaid = !filters.hidePaid)) })
            }
            if (filters.hidePaid) item("mixed") {
                SettingsToggleRow("Include mixed offers",
                    "Also show titles listed as both included and available to rent or buy.",
                    filters.allowMixed, { update(filters.copy(allowMixed = !filters.allowMixed)) })
            }
            item("mine") {
                SettingsToggleRow("Only my subscriptions", when {
                    !filters.onlyMine -> "Choose services manually. ReSeq can’t check your accounts."
                    count == 0 -> "Choose at least one service below to see subscription offers."
                    count == 1 -> "Showing subscription offers from one service. Channels are separate."
                    else -> "Showing subscription offers from $count services. Channels are separate."
                },filters.onlyMine, { update(filters.copy(onlyMine = !filters.onlyMine)) })
            }
            if (tv && apps.isEmpty()) item("empty") {
                androidx.tv.material3.Text("No supported streaming apps are visible on this TV.")
            }
            if (tv && !filters.onlyMine) items(apps, key = { it.pkg }) { app ->
                val key = app.key(profile)
                var enabled by remember(key) { mutableStateOf(context.flag(key, true)) }
                SettingsToggleRow(app.label, "Show in Sources", enabled, {
                    enabled = !enabled
                    context.flagSet(key, enabled)
                })
            }
            if (filters.onlyMine) items(services,key = { "service:$it" }) { service ->
                val selected = service in filters.subscriptions
                SettingsToggleRow(service, null, selected, {
                    val choices = if (selected) filters.subscriptions - service else filters.subscriptions + service
                    update(filters.copy(subscriptions = choices))
                })
            }
        }
        MenuAction("Done") { open = false }
    }
}
