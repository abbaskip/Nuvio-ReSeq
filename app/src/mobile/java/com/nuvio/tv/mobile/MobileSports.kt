// Adapted from the My Sports rows and All Events day tabs in NuvioPlusIPTV-Mobile. See NOTICE-MOBILE.md.
package com.nuvio.tv.mobile

import androidx.compose.foundation.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.ui.text.style.TextAlign
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.sports.*

import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal typealias WatchFixture = (LiveChannel, SportsEvent) -> Unit

internal val LocalMobileReplay = staticCompositionLocalOf<(SportsLaunch.Catchup) -> Boolean> { { false } }

@Composable
internal fun MobileSports(onWatch: WatchFixture, vm: SportsViewModel = hiltViewModel()) {
    var chip by rememberSaveable { mutableStateOf<String?>(null) }
    var day by rememberSaveable { mutableIntStateOf(0) }
    var eventId by rememberSaveable { mutableStateOf<String?>(null) }
    var tool by rememberSaveable { mutableStateOf<String?>(null) }
    val loading by vm.loading.collectAsStateWithLifecycle()
    val problem by vm.problem.collectAsStateWithLifecycle()
    val use24h by vm.use24h.collectAsStateWithLifecycle()
    val request by rememberUpdatedState(SportsPageRequest(day, chip, eventId))
    val page = remember(vm) { vm.page(snapshotFlow { request }) }
        .collectAsStateWithLifecycle(null).value?.takeIf { it.request.day == day && it.request.chip == chip }
    val follows by vm.follows.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val active = page?.filters.displayChip(chip, follows)
    val allowed by vm.repo.channelLookupAllowed.collectAsStateWithLifecycle()
    LifecycleStartEffect(vm) {
        vm.repo.setViewing(true)
        onStopOrDispose { vm.repo.setViewing(false) }
    }
    var dayError by remember(day) { mutableStateOf<String?>(null) }
    LaunchedEffect(day, active, allowed) {
        if (allowed && day != 0 && active == CHIP_ALL) dayError = vm.repo.loadDay(day)
    }
    val fmt = DateTimeFormatter.ofPattern("EEE d", LocalConfiguration.current.locales[0])
    val open: (SportsEvent) -> Unit = { eventId = it.id }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val tileWidth = if (maxWidth < 520.dp) (maxWidth - 44.dp).coerceAtLeast(160.dp)
            else ((maxWidth - 44.dp) / 2).coerceIn(236.dp, 340.dp)
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SectionTitle("Sports Hub") }
                MediaIconAction("Refresh", Icons.Default.Refresh) { vm.repo.refreshNow() }
                MediaIconAction("Options", Icons.Default.Tune) { tool = "Options" }
            }
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                items(listOf(CHIP_MINE to "My Sports", CHIP_ALL to "All events", CHIP_TV_NOW to "On TV now")) { (id, name) ->
                    SportFilter(name, selected = active == id) { chip = id }
                }
                if (page?.filters?.showLocals(active) == true) {
                    item { SportFilter("Locals", selected = active == CHIP_LOCALS) { chip = CHIP_LOCALS } }
                    val choices = page?.localSports.orEmpty().filter { active.startsWith(CHIP_LOCALS) || active == CHIP_SPORT + it.name }
                    items(choices, key = { CHIP_LOCAL_SPORT + it.name }) { sport ->
                        val key = CHIP_LOCAL_SPORT + sport.name
                        SportFilter(sport.label + " Locals", selected = active == key) { chip = key }
                    }
                }
                items(page?.filters?.followedSports.orEmpty()) { sport ->
                    SportFilter(sport.icon, selected = active == CHIP_SPORT + sport.name, description = stringResource(sport.labelRes)) { chip = CHIP_SPORT + sport.name }
                }
                item { Spacer(Modifier.padding(horizontal = 3.dp).size(1.dp, 20.dp).background(sportBorderColor())) }
                item { MediaIconAction("Teams", Icons.Default.Groups) { tool = "Teams" } }
                item { MediaIconAction("Tables", Icons.Default.Leaderboard) { tool = "Tables" } }
                item { MediaIconAction("Alerts", Icons.Default.Notifications) { tool = "Alerts" } }
            }
            if (active == CHIP_ALL || active.startsWith(CHIP_LOCALS)) {
                val dates = rememberLazyListState(initialFirstVisibleItemIndex = SportsRepository.DAYS_BACK + day)
                LazyRow(state = dates, contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(((-SportsRepository.DAYS_BACK)..SportsRepository.DAYS_AHEAD).toList()) { i ->
                        SportFilter(if (i == 0) "Today" else fmt.format(LocalDate.now().plusDays(i.toLong())), selected = day == i) { day = i }
                    }
                }
            }
            HorizontalDivider(color = sportBorderColor())
            MobileSportsEventList(page, day, active, dayError ?: problem, loading, use24h, settings.hideScores, tileWidth, open)
        }
    }
    val event = page?.opened?.takeIf { it.id == eventId }
    tool?.let { if (it == "Options") MobileSportsPreferences(vm) { tool = null } else MobileSportsTools(it, { tool = null }, vm = vm) }
    if (event != null) {
        FixtureSheet(event, page.matches[event.id].orEmpty(), onWatch, { eventId = null }, vm)
    }
}

@Composable
internal fun MobileSportsEventList(
    page: SportsPageLists?, day: Int, active: String, problem: String?, loading: Boolean,
    use24h: Boolean, hideScores: Boolean, tileWidth: androidx.compose.ui.unit.Dp, open: (SportsEvent) -> Unit
) {
    val timeline = active == CHIP_ALL || active.startsWith(CHIP_LOCALS)
    val listState = key(day, active) { rememberLazyListState() }
    var entryComplete by rememberSaveable(day, active) { mutableStateOf(false) }
    val entry = page?.shown?.getOrNull(page.entryIndex)
    val hasMessage = problem != null
    val userScroll = remember(day, active) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y != 0f && source == NestedScrollSource.UserInput) entryComplete = true
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(day, active, entry?.id, page?.entryIndex, page?.entrySettled, hasMessage) {
        if (timeline && !entryComplete && entry != null && page != null) {
            listState.scrollToItem(page.entryIndex + if (hasMessage) 1 else 0)
            entryComplete = page.entrySettled
        }
    }
    LazyColumn(state = listState, modifier = Modifier.nestedScroll(userScroll).onPreviewKeyEvent {
        if (it.type == KeyEventType.KeyDown) entryComplete = true
        false
    },
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        problem?.let { item { Label(it) } }
        val teams = page?.teams
        if (teams != null) {
            items(teams.rows, key = { it.key }) { row ->
                Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 7.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(3.dp, 15.dp).background(MaterialTheme.colorScheme.primary))
                    Label(row.title, strong = true, lines = 2)
                    HorizontalDivider(Modifier.weight(1f), color = sportBorderColor())
                }
                LazyRow(state = rememberLazyListState(initialFirstVisibleItemIndex = row.startIndex.coerceAtLeast(0)),
                    horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    items(row.events, key = { it.id }) { ev ->
                        FixtureTile(ev, hideScores, use24h, Modifier.width(tileWidth), page?.matches?.get(ev.id)?.firstOrNull()?.channel, open)
                    }
                }
            }
            if (teams.rows.isEmpty()) item { Label("Follow a team from an event to see its games here.") }
        } else {
            val fixtures = page?.shown.orEmpty()
            itemsIndexed(fixtures, key = { _, event -> event.id }) { index, ev ->
                // Let even the last kickoff sit at the top of today's viewport.
                val slot = if (timeline && day == 0 && index == fixtures.lastIndex) Modifier.fillParentMaxHeight() else Modifier
                Box(slot) {
                    FixtureTile(ev, hideScores, use24h, Modifier.fillMaxWidth(), page?.matches?.get(ev.id)?.firstOrNull()?.channel) {
                        entryComplete = true
                        open(it)
                    }
                }
            }
            if (page?.shown.isNullOrEmpty()) item { Label(if (loading || page == null) "Loading fixtures…" else "No fixtures for this selection.") }
        }
    }
}

@Composable
internal fun CalendarFixtureSheet(fixture: SportsEvent, onWatch: WatchFixture, onClose: () -> Unit,
    vm: SportsViewModel = hiltViewModel()) {
    val event = remember(vm, fixture) { vm.calendarFixture(fixture.id) ?: fixture }
    val general by vm.matches.collectAsStateWithLifecycle()
    val verified by remember(vm, event) { vm.repo.calendarChannels(event) }.collectAsStateWithLifecycle(emptyList())
    LifecycleStartEffect(vm) {
        vm.repo.setViewing(true)
        onStopOrDispose { vm.repo.setViewing(false) }
    }
    FixtureSheet(event, (verified + general[event.id].orEmpty()).distinctBy { it.channel.key }, onWatch, onClose, vm)
}

@Composable
private fun FixtureSheet(event: SportsEvent, channels: List<ChannelMatch>, onWatch: WatchFixture,
    onClose: () -> Unit, vm: SportsViewModel) {
    val follows by vm.follows.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val use24h by vm.use24h.collectAsStateWithLifecycle()
    val allowed by vm.repo.channelLookupAllowed.collectAsStateWithLifecycle()
    DisposableEffect(vm, event.id) {
        vm.repo.focusEvent(event.id)
        onDispose { vm.repo.focusEvent(null) }
    }
    LaunchedEffect(event.id, allowed) { if (allowed) vm.repo.loadEventChannels(event) }
    val addonMatches = rememberSportsAddonMatches(event, vm)
    val extras = rememberGameExtras(event, vm)
    val replay = LocalMobileReplay.current
    var table by rememberSaveable(event.id) { mutableStateOf(false) }
    var tool by rememberSaveable(event.id) { mutableStateOf<String?>(null) }
    var recording by rememberSaveable(event.id) { mutableStateOf<String?>(null) }
    var message by remember(event.id) { mutableStateOf("") }
    TouchSheet(onClose) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
            if (event.sides.size == 2) SectionTitle(event.title)
            FixtureTile(event, settings.hideScores, use24h, Modifier.fillMaxWidth())
            val reminded = follows.reminders.firstOrNull { it.eventId == event.id }
            if (event.startMs > System.currentTimeMillis()) {
                Action(if (reminded == null) "Remind me" else "Remove reminder", selected = reminded != null) { vm.repo.toggleReminder(event) }
                if (reminded != null) Action("Tune automatically", selected = reminded.autoSwitch ?: settings.autoSwitch) {
                    vm.repo.setAutoSwitch(event, !(reminded.autoSwitch ?: settings.autoSwitch))
                }
            }
            event.sides.forEach { side ->
                val team = side.team
                Action((if (follows.followsTeam(team)) "Unfollow " else "Follow ") + team.name) { vm.repo.toggleTeam(team) }
            }
            if (channels.isEmpty() && addonMatches.isNullOrEmpty()) {
                Label(if (addonMatches == null) "Checking sports add-ons…" else "No matching channels", Modifier.padding(8.dp))
            }
            Action("Match channels") { tool = "channels" }
            event.scheduleUrl?.let { url ->
                val uri = androidx.compose.ui.platform.LocalUriHandler.current
                Action("Official schedule") {
                    runCatching { uri.openUri(url) }.onFailure { message = "Unable to open the schedule." }
                }
            }
            Action("Sports coverage lookup") { tool = "lookup" }
            channels.forEach { match ->
                FixtureChannelRow(match.channel.sportsChannelLabel, canRecord = event.state != GameState.POST,
                    canReplay = match.catchup && event.startMs <= System.currentTimeMillis(),
                    onRecord = { recording = match.channel.key },
                    onWatch = { onClose(); onWatch(match.channel, event) },
                    onReplay = {
                        val request = if (vm.watchFromStart(event, match)) SportsLaunch.takeCatchup() else null
                        if (request != null && replay(request)) onClose() else message = "Replay is unavailable on this channel."
                    })
            }
            if (!addonMatches.isNullOrEmpty()) {
                SectionTitle(if (event.state == GameState.POST) "Replays and highlights" else "Sports add-ons")
                addonMatches.forEach { match ->
                    Action(match.channel.sportsChannelLabel) { onClose(); onWatch(match.channel, event) }
                }
            }
            if (message.isNotBlank()) Label(message)
            if (SportsCatalog.league(event.leagueId)?.let(vm.repo::mayHaveTable) == true) Action("League table") { table = true }
            extras?.let { x ->
                listOfNotNull(x.venue, x.city, x.conditions, x.referee?.let { "Referee · $it" }, x.attendance?.let { "Attendance · $it" }).forEach { Label(it) }
                x.lineups.forEach { lineup -> SectionTitle(lineup.team); Label(listOfNotNull(lineup.formation, lineup.players.joinToString(", ")).joinToString(" · ")) }
                if (!settings.hideScores) {
                    x.stats.forEach { stat -> Label("${stat.away}  ·  ${stat.label}  ·  ${stat.home}") }
                    x.performers.forEach { p -> Label(p.name + " · " + p.category + " · " + p.line) }
                    x.form.forEach { f -> Label(f.team + " · " + f.results.joinToString(" ")) }
                    x.meetings.forEach { m -> Label(m.text) }
                }
            }
        }
    }
    if (table) MobileSportsTools("Tables", { table = false }, event.leagueId, vm)
    channels.firstOrNull { it.channel.key == recording }?.let { match ->
        TouchSheet({ recording = null }) {
            BrowseHeading("Record on " + match.channel.sportsChannelLabel) { recording = null }
            LazyColumn(contentPadding = PaddingValues(10.dp)) {
                items(listOf(60, 90, 120, 180, 240)) { minutes ->
                    Action("$minutes min", Modifier.fillMaxWidth()) {
                        message = vm.record(event, match, minutes)
                        recording = null
                    }
                }
            }
        }
    }
    if (tool == "channels") MobileFixtureChannels(event, channels, vm) { tool = null }
    if (tool == "lookup") MobileSportsLookup(event, vm) { tool = null }
}

@Composable
internal fun FixtureChannelRow(label: String, canRecord: Boolean, canReplay: Boolean,
    onRecord: () -> Unit, onWatch: () -> Unit, onReplay: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (canRecord) Row(Modifier.size(50.dp).mediaPanel().semantics { contentDescription = "Record on $label" }
            .clickable(role = Role.Button, onClick = onRecord), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterHorizontally)) {
            Text("REC", fontSize = 12.sp, maxLines = 1)
            Icon(Icons.Default.FiberManualRecord, null, Modifier.size(10.dp), tint = Color(0xFFFF565D))
        }
        Box(Modifier.weight(1f).heightIn(min = 50.dp).mediaPanel().clickable(role = Role.Button, onClick = onWatch)
            .padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
            Text(label, Modifier.basicMarquee(), fontSize = 15.sp, textAlign = TextAlign.Center, maxLines = 1)
        }
        if (canReplay) MediaIconAction("Replay from start on $label", Icons.Default.Replay, onClick = onReplay)
    }
}
