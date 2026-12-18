package com.nuvio.tv.ui.screens.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import com.nuvio.tv.livetv.tvheadend.TvheadendChannel
import com.nuvio.tv.livetv.tvheadend.TvheadendClient
import com.nuvio.tv.livetv.tvheadend.TvheadendDvrEntry
import com.nuvio.tv.livetv.tvheadend.TvheadendDvrList
import com.nuvio.tv.livetv.tvheadend.TvheadendProgramme
import com.nuvio.tv.livetv.tvheadend.TvheadendRule
import com.nuvio.tv.livetv.tvheadend.TvheadendServer
import com.nuvio.tv.livetv.tvheadend.TvheadendSettingsModel
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Date

private enum class TvheadendView { SERVER, CHANNELS, GUIDE, TIMERS, RECORDINGS, FAILED, RULES }

@Composable
internal fun TvheadendSettingsContent(modifier: Modifier = Modifier, model: TvheadendSettingsModel = hiltViewModel()) {
    val configuration by model.configuration.collectAsStateWithLifecycle()
    val current = configuration ?: return
    key(current.profile, current.server) {
        TvheadendServerContent(current.server, modifier) { model.save(current.profile, it) }
    }
}

@Composable
private fun TvheadendServerContent(server: TvheadendServer?, modifier: Modifier, saveServer: suspend (TvheadendServer?) -> Unit) {
    val client = remember(server) { server?.let(::TvheadendClient) }
    val scope = rememberCoroutineScope()
    var page by remember { mutableStateOf(TvheadendView.SERVER) }
    var pageOffset by remember { mutableStateOf(0) }
    var revision by remember { mutableStateOf(0) }
    var channels by remember { mutableStateOf(emptyList<TvheadendChannel>()) }
    var groupNames by remember { mutableStateOf(emptyMap<String, String>()) }
    var group by remember { mutableStateOf<String?>(null) }
    var groupPicker by remember { mutableStateOf(false) }
    var channel by remember { mutableStateOf<TvheadendChannel?>(null) }
    var guide by remember { mutableStateOf(emptyList<TvheadendProgramme>()) }
    var recordings by remember { mutableStateOf(emptyList<TvheadendDvrEntry>()) }
    var rules by remember { mutableStateOf(emptyList<TvheadendRule>()) }
    var more by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var actions by remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
    var playback by remember { mutableStateOf<TvheadendPlayback?>(null) }

    fun open(next: TvheadendView) {
        page = next
        pageOffset = 0
        status = null
        more = false
        guide = emptyList()
        recordings = emptyList()
    }

    fun parentPage() = if (page == TvheadendView.GUIDE) TvheadendView.CHANNELS else TvheadendView.SERVER

    BackHandler(page != TvheadendView.SERVER && actions == null && playback == null && !editing && !groupPicker) { open(parentPage()) }

    fun change(message: String, action: suspend () -> Unit) {
        if (busy) return
        actions = null
        busy = true
        scope.launch {
            try {
                action()
                status = message
                revision += 1
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = tvheadendMessage(e)
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(client, page, pageOffset, channel, revision, playback) {
        if (client == null || page == TvheadendView.SERVER || playback != null) return@LaunchedEffect
        busy = true
        try {
            when (page) {
                TvheadendView.CHANNELS -> {
                    channels = client.channels()
                    groupNames = client.groups()
                }
                TvheadendView.GUIDE -> channel?.let { selected ->
                    val result = client.guide(selected, pageOffset)
                    guide = result.items
                    more = result.more
                }
                TvheadendView.TIMERS, TvheadendView.RECORDINGS, TvheadendView.FAILED -> {
                    val list = when (page) {
                        TvheadendView.TIMERS -> TvheadendDvrList.UPCOMING
                        TvheadendView.FAILED -> TvheadendDvrList.FAILED
                        else -> TvheadendDvrList.FINISHED
                    }
                    val result = client.recordings(list, pageOffset)
                    recordings = result.items
                    more = result.more
                }
                TvheadendView.RULES -> rules = client.rules()
                TvheadendView.SERVER -> Unit
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            status = tvheadendMessage(e)
        } finally {
            busy = false
        }
    }
    LaunchedEffect(client, page, playback, actions, busy) {
        if (client == null || page == TvheadendView.SERVER || playback != null || actions != null || busy) return@LaunchedEffect
        delay(30_000)
        revision++
    }

    if (editing) TvheadendServerForm(server, { editing = false }) { draft ->
        editing = false
        change("Tvheadend server saved.") { saveServer(draft) }
    }
    actions?.invoke()
    if (server != null && client != null) playback?.let {
        TvheadendPlayer(server, client, it, onBack = { playback = null })
    }

    key(page) {
        LazyColumn(modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (page == TvheadendView.SERVER) item("beta") {
                Text("Tvheadend integration is in beta.", color = NuvioTheme.colors.TextSecondary)
            }
            if (busy || status != null) item("status") {
                Text(if (busy) "Contacting Tvheadend…" else status.orEmpty(), color = NuvioTheme.colors.TextSecondary)
            }
            if (server == null || client == null) {
                item("add") { SettingsActionRow("Add Tvheadend server", "Use the address of your Tvheadend web interface", onClick = { editing = true }) }
                return@LazyColumn
            }
            if (page != TvheadendView.SERVER) {
                item("back") { SettingsActionRow(if (page == TvheadendView.GUIDE) "Back to channels" else "Back to ${server.name}",
                    onClick = { open(parentPage()) }) }
                item("refresh") { SettingsActionRow("Refresh from server", onClick = { if (!busy) revision++ }) }
            }
            when (page) {
                TvheadendView.SERVER -> {
                    item("channels") { SettingsActionRow("Channels and guide", "Watch TV or radio and schedule recordings", onClick = { open(TvheadendView.CHANNELS) }) }
                    item("recordings") { SettingsActionRow("Recordings", "On Tvheadend", onClick = { open(TvheadendView.RECORDINGS) }) }
                    item("failed") { SettingsActionRow("Failed recordings", "On Tvheadend", onClick = { open(TvheadendView.FAILED) }) }
                    item("timers") { SettingsActionRow("Upcoming recordings", "On Tvheadend", onClick = { open(TvheadendView.TIMERS) }) }
                    item("rules") { SettingsActionRow("Series and recurring timers", "On Tvheadend", onClick = { open(TvheadendView.RULES) }) }
                    item("edit") { SettingsActionRow("Server settings", server.name, onClick = { editing = true }) }
                    item("test") { SettingsActionRow("Test connection", onClick = {
                        change("Tvheadend HTTP and HTSP are reachable.") { client.testConnection() }
                    }) }
                    item("remove") { SettingsActionRow("Remove server", onClick = {
                        actions = { TvheadendConfirm("Remove server?", "Remove", { actions = null }) {
                            change("Server removed.") { saveServer(null) }
                        } }
                    }) }
                }
                TvheadendView.CHANNELS -> {
                    if (groupNames.isNotEmpty()) item("groups") {
                        SettingsActionRow("Channel group", groupNames[group] ?: "All channels", onClick = { groupPicker = true })
                    }
                    items(channels.filter { group == null || group in it.groups }, key = { it.id }) { selected ->
                        SettingsActionRow(selected.name, selected.number, onClick = { channel = selected; open(TvheadendView.GUIDE) })
                    }
                }
                TvheadendView.GUIDE -> channel?.let { selected ->
                    val now = System.currentTimeMillis() / 1000
                    val current = guide.firstOrNull { it.start <= now && it.stop > now }
                    item("watch") { SettingsActionRow("Watch ${selected.name}", onClick = {
                        playback = TvheadendPlayback.Live(selected, current)
                    }) }
                    item("manual") { SettingsActionRow("Schedule by time", "On Tvheadend", onClick = {
                        actions = { TvheadendManualTimer(selected, recurring = false, onDismiss = { actions = null }) { title, start, stop, _, _, _ ->
                            change("Recording scheduled on Tvheadend.") { client.record(selected, title, start, stop) }
                        } }
                    }) }
                    item("recurring") { SettingsActionRow("Schedule a recurring timer", "On Tvheadend", onClick = {
                        actions = { TvheadendManualTimer(selected, recurring = true, onDismiss = { actions = null }) { title, _, _, start, stop, days ->
                            change("Recurring timer created on Tvheadend.") { client.recordRecurring(selected, title, start, stop, days) }
                        } }
                    }) }
                    item("instant") { SettingsActionRow("Record now", "On Tvheadend", onClick = {
                        if (current?.recordingId?.isNotBlank() == true) status = "This programme already has a Tvheadend recording."
                        else if (current != null) change("Recording requested on Tvheadend.") { client.record(current) }
                        else actions = { TvheadendManualTimer(selected, recurring = false, onDismiss = { actions = null }) { title, start, stop, _, _, _ ->
                            change("Recording requested on Tvheadend.") { client.record(selected, title, start, stop) }
                        } }
                    }) }
                    items(guide, key = { it.id }) { programme ->
                        SettingsActionRow(programme.title, listOf(tvheadendDate(programme.start), programme.recordingState).filter(String::isNotBlank).joinToString(" · "),
                            onClick = { actions = { TvheadendProgrammeDialog(programme, { actions = null },
                                record = { change("Recording scheduled on Tvheadend.") { client.record(programme) } },
                                series = { change("Series timer created on Tvheadend.") { client.recordSeries(selected, programme) } },
                                cancel = { change("Recording cancelled on Tvheadend.") { client.cancel(programme.recordingId) } }) } })
                    }
                }
                TvheadendView.TIMERS, TvheadendView.RECORDINGS, TvheadendView.FAILED -> {
                    items(recordings, key = { it.id }) { entry ->
                        SettingsActionRow(entry.title, listOfNotNull(entry.channel.takeIf(String::isNotBlank),
                            tvheadendDate(entry.start), entry.status.takeIf(String::isNotBlank), "On Tvheadend").joinToString(" · "),
                            onClick = { actions = { NuvioDialog(onDismiss = { actions = null }, title = entry.title) {
                                if (entry.playable) SettingsActionRow("Play from server", onClick = {
                                    actions = null
                                    playback = TvheadendPlayback.Recording(entry)
                                })
                                val label = when { entry.recording -> "Stop recording"; page == TvheadendView.TIMERS -> "Cancel timer"; else -> "Delete from server" }
                                SettingsActionRow(label, onClick = {
                                    actions = { TvheadendConfirm("$label?", label, { actions = null }) {
                                        change("Tvheadend recording updated.") {
                                            when { entry.recording -> client.stop(entry.id); page == TvheadendView.TIMERS -> client.cancel(entry.id); else -> client.delete(entry.id) }
                                        }
                                    } }
                                })
                            } } })
                    }
                }
                TvheadendView.RULES -> items(rules, key = { it.id }) { rule ->
                    SettingsActionRow(rule.title, (if (rule.recurring) "Recurring timer" else "Series recording") +
                        if (rule.enabled) " · On Tvheadend" else " · Disabled", onClick = {
                        actions = { NuvioDialog(onDismiss = { actions = null }, title = rule.title) {
                            SettingsActionRow(if (rule.enabled) "Disable rule" else "Enable rule", "On Tvheadend", onClick = {
                                change("Rule updated on Tvheadend.") { client.setRuleEnabled(rule, !rule.enabled) }
                            })
                            SettingsActionRow("Delete rule", "On Tvheadend", onClick = {
                                actions = { TvheadendConfirm("Delete recording rule?", "Delete rule", { actions = null }) {
                                    change("Rule deleted on Tvheadend.") { client.delete(rule.id) }
                                } }
                            })
                        } }
                    })
                }
            }
            if (pageOffset > 0) item("previous") { SettingsActionRow("Previous page", onClick = { if (!busy) pageOffset -= TvheadendClient.PAGE_SIZE }) }
            if (more) item("next") { SettingsActionRow("Next page", onClick = { if (!busy) pageOffset += TvheadendClient.PAGE_SIZE }) }
        }
    }
    if (groupPicker) NuvioDialog(onDismiss = { groupPicker = false }, title = "Channel group") {
        LazyColumn(Modifier.weight(1f, fill = false)) {
            item { SettingsActionRow("All channels", onClick = { group = null; groupPicker = false }) }
            items(groupNames.entries.sortedBy { it.value }) { (id, name) ->
                SettingsActionRow(name, onClick = { group = id; groupPicker = false })
            }
        }
    }
}

@Composable
private fun TvheadendServerForm(server: TvheadendServer?, onDismiss: () -> Unit, onSave: (TvheadendServer) -> Unit) {
    SourceFormDialog(title = if (server == null) "Add Tvheadend server" else "Tvheadend server settings", fields = listOf(
        FormField("Name", "Tvheadend", server?.name.orEmpty()),
        FormField("Server address", "http://192.168.1.10:9981", server?.editableAddress().orEmpty()),
        FormField("Username", "Optional", server?.username.orEmpty()),
        FormField("Password", "Optional", server?.password.orEmpty()),
        FormField("HTSP port", "9982", server?.htspPort?.toString() ?: "9982"),
        FormField("HTTP streaming profile", "Server default", server?.streamProfile.orEmpty()),
        FormField("DVR profile ID", "Server default", server?.dvrProfile.orEmpty()),
        FormField("HTSP streaming profile", "Server default", server?.htspProfile.orEmpty())
    ), onDismiss = onDismiss, validate = { values ->
        when {
            TvheadendServer.address(values[1]) == null -> "Enter a valid HTTP or HTTPS server address."
            values[4].isNotBlank() && values[4].toIntOrNull()?.let { it in 1..65535 } != true -> "Enter an HTSP port between 1 and 65535."
            else -> null
        }
    }, onSave = { values, _ ->
        val address = TvheadendServer.address(values[1]) ?: return@SourceFormDialog
        onSave(TvheadendServer(values[0].ifBlank { "Tvheadend" }, address, values[2], values[3], values[4].toIntOrNull() ?: 9982, values[5], values[6], values[7]))
    })
}

@Composable
private fun TvheadendConfirm(title: String, label: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    NuvioDialog(onDismiss = onDismiss, title = title) {
        SettingsDialogActionRow {
            SettingsDialogActionButton("Back", onDismiss)
            SettingsDialogActionButton(label, onConfirm)
        }
    }
}

@Composable
private fun TvheadendProgrammeDialog(programme: TvheadendProgramme, close: () -> Unit, record: () -> Unit, series: () -> Unit, cancel: () -> Unit) {
    NuvioDialog(onDismiss = close, title = programme.title) {
        Text(tvheadendDate(programme.start))
        if (programme.summary.isNotBlank()) Text(programme.summary, maxLines = 5)
        if (programme.stop > System.currentTimeMillis() / 1000) {
            if (programme.recordingId.isBlank()) SettingsActionRow("Record programme", "On Tvheadend", onClick = record)
            else if (programme.recordingState == "scheduled") SettingsActionRow("Cancel timer", "On Tvheadend", onClick = cancel)
            SettingsActionRow("Record series", if (programme.series) "Match the series ID on Tvheadend" else "Match the exact title on this channel", onClick = series)
        }
    }
}

@Composable
private fun TvheadendManualTimer(channel: TvheadendChannel, recurring: Boolean, onDismiss: () -> Unit,
    save: (String, Long, Long, String, String, List<Int>) -> Unit
) {
    val now = remember { LocalDateTime.now().withSecond(0).withNano(0) }
    val formatter = remember { DateTimeFormatter.ofPattern(if (recurring) "HH:mm" else "uuuu-MM-dd HH:mm").withResolverStyle(ResolverStyle.STRICT) }
    val start = if (recurring) now.toLocalTime().format(formatter) else now.format(formatter)
    val stop = if (recurring) now.plusHours(1).toLocalTime().format(formatter) else now.plusHours(1).format(formatter)
    fun time(value: String): Long {
        val date = LocalDateTime.parse(value, formatter)
        val zone = ZoneId.systemDefault()
        val offset = zone.rules.getValidOffsets(date).singleOrNull() ?: error("Ambiguous or skipped local time")
        return date.toEpochSecond(offset)
    }
    fun days(value: String) = value.split(',').mapNotNull { it.trim().toIntOrNull() }.filter { it in 1..7 }.distinct()
    SourceFormDialog(title = if (recurring) "Recurring timer on Tvheadend" else "Record on Tvheadend", fields = buildList {
        add(FormField("Title", channel.name, channel.name))
        add(FormField(if (recurring) "Start (server time)" else "Start (device time)", start, start))
        add(FormField(if (recurring) "Stop (server time)" else "Stop (device time)", stop, stop))
        if (recurring) add(FormField("Days (1 = Mon, 7 = Sun)", "1,2,3,4,5,6,7", "1,2,3,4,5,6,7"))
    }, onDismiss = onDismiss, validate = { values ->
        runCatching {
            if (recurring) {
                val from = LocalTime.parse(values[1], formatter)
                val to = LocalTime.parse(values[2], formatter)
                require(from != to && days(values[3]).size == values[3].split(',').size)
            } else require(time(values[2]) > maxOf(time(values[1]), System.currentTimeMillis() / 1000))
        }.exceptionOrNull()?.let { if (recurring) "Enter different times (HH:mm) and valid weekdays." else "Enter a valid start and a future stop (yyyy-MM-dd HH:mm)." }
    }, onSave = { values, _ ->
        if (recurring) save(values[0].ifBlank { channel.name }, 0, 0, values[1], values[2], days(values[3]))
        else save(values[0].ifBlank { channel.name }, time(values[1]), time(values[2]), "", "", emptyList())
    })
}

private fun tvheadendDate(seconds: Long): String = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(seconds * 1000))

internal fun tvheadendMessage(error: Exception): String = when (error) {
    is java.net.SocketTimeoutException -> "Tvheadend did not respond in time. Refresh the list before retrying a recording request."
    is java.net.UnknownHostException, is java.net.ConnectException -> "Could not connect to the Tvheadend server."
    is java.io.IOException -> error.message?.takeIf { it.startsWith("Tvheadend") } ?: "Could not contact Tvheadend."
    else -> "The Tvheadend request could not be completed."
}
