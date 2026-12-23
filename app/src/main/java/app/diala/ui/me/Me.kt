package app.diala.ui.me

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.diala.BuildConfig
import app.diala.R
import app.diala.data.local.AppDb
import app.diala.data.local.SecureStore
import app.diala.data.local.Settings
import app.diala.data.net.Closes
import app.diala.data.net.DialaApi
import app.diala.data.net.HealthChecklist
import app.diala.data.net.Leaderboard
import app.diala.data.net.Performance
import app.diala.data.net.TrackingInfo
import app.diala.data.net.VersionCheck
import app.diala.data.repo.Cache
import app.diala.tracking.TrackingEngine
import app.diala.tracking.Work
import app.diala.ui.components.DCard
import app.diala.ui.components.Fmt
import app.diala.ui.components.ListScreen
import app.diala.ui.components.SectionTitle
import app.diala.ui.components.StateBox
import app.diala.ui.components.StatusChip
import app.diala.ui.components.UiState
import app.diala.ui.components.bottomSpace
import app.diala.ui.main.LoadVm
import app.diala.ui.main.Nav
import app.diala.ui.main.Routes
import app.diala.ui.onboarding.setLanguage
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import java.util.Locale
import javax.inject.Inject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SubPage(title: String, n: Nav, content: @Composable () -> Unit) {
    Scaffold(topBar = { TopAppBar(title = { Text(title) },
        navigationIcon = { IconButton({ n.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } }) }) { pad ->
        androidx.compose.foundation.layout.Box(Modifier.padding(pad)) { content() }
    }
}

@HiltViewModel
class MeVm @Inject constructor(val store: SecureStore, settings: Settings) : ViewModel() {
    val permissionsLost = settings.watch(Settings.K.permissionsLost)
}

@Composable
fun MeScreen(n: Nav, onLogout: () -> Unit, onUpdate: (VersionCheck) -> Unit, update: StateFlow<VersionCheck?>, vm: MeVm = hiltViewModel()) {
    val upd by update.collectAsState()
    val lost by vm.permissionsLost.collectAsState(false)
    ListScreen {
        item { DCard { Column {
            Text(vm.store.userName ?: "", style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.telecaller), style = MaterialTheme.typography.bodyMedium)
        } } }
        if (lost == true) item { DCard(onClick = { n.to(Routes.HEALTH) }) { StatusChip(stringResource(R.string.tracking_stopped_banner), "red") } }
        upd?.let { v -> item { DCard(onClick = { onUpdate(v) }) { Column {
            Text(stringResource(R.string.update_available, v.latestVersionName ?: ""), style = MaterialTheme.typography.titleMedium)
            v.notes?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        } } } }
        listOf(Routes.PERF to R.string.performance, Routes.CLOSES to R.string.my_closes, Routes.BOARD to R.string.leaderboard,
            Routes.HEALTH to R.string.phone_health, Routes.TRACKED to R.string.what_is_tracked, Routes.SETTINGS to R.string.settings).forEach { (r, l) ->
            item { ListItem(headlineContent = { Text(stringResource(l)) }, trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) },
                modifier = Modifier.heightIn(min = 56.dp).padding(horizontal = 4.dp).clickable { n.to(r) }) }
        }
        bottomSpace()
    }
}


// ------------------------------------------------------------ performance
@HiltViewModel
class PerfVm @Inject constructor(cache: Cache, private val api: DialaApi) : LoadVm<Performance>(cache, Performance.serializer()) {
    val period = MutableStateFlow("week")
    override val cacheKey get() = "perf:${period.value}"
    override suspend fun fetch() = api.performance(period.value)
    fun set(p: String) { period.value = p; load() }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PerformanceScreen(n: Nav, vm: PerfVm = hiltViewModel()) {
    val st by vm.state.collectAsState()
    val period by vm.period.collectAsState()
    LaunchedEffect(Unit) { vm.load() }
    SubPage(stringResource(R.string.performance), n) {
        Column {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(16.dp, 8.dp)) {
                listOf("week" to R.string.this_week, "month" to R.string.this_month).forEachIndexed { i, (k, l) ->
                    SegmentedButton(period == k, { vm.set(k) }, SegmentedButtonDefaults.itemShape(i, 2)) { Text(stringResource(l)) }
                }
            }
            StateBox(st, onRefresh = { vm.load() }) { p ->
                fun m(k: String) = (p.metrics[k] as? JsonPrimitive)?.doubleOrNull
                ListScreen {
                    item {
                        FlowRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Tile(stringResource(R.string.m_calls), m("calls_made")?.toInt()?.toString())
                            Tile(stringResource(R.string.m_talk), m("talk_seconds")?.let { Fmt.talk(it.toInt()) })
                            Tile(stringResource(R.string.m_connect), m("connect_rate")?.let { "${(it * if (it <= 1) 100 else 1).toInt()}%" })
                            Tile(stringResource(R.string.m_followup_on_time), m("followup_on_time_pct")?.let { "${it.toInt()}%" })
                            Tile(stringResource(R.string.m_visits), m("site_visits_done")?.toInt()?.toString())
                            Tile(stringResource(R.string.m_bookings), m("bookings")?.toInt()?.toString())
                            Tile(stringResource(R.string.m_rank), (p.metrics["rank"] as? JsonPrimitive)?.intOrNull?.let { "#$it" })
                        }
                    }
                    if (p.series.isNotEmpty()) item {
                        SectionTitle(stringResource(R.string.calls_per_day))
                        val values = p.series.map { (it["calls_made"] as? JsonPrimitive)?.doubleOrNull ?: 0.0 }
                        val c = MaterialTheme.colorScheme.primary
                        Canvas(Modifier.fillMaxWidth().height(140.dp).padding(16.dp)) {
                            val max = (values.maxOrNull() ?: 1.0).coerceAtLeast(1.0)
                            val step = if (values.size > 1) size.width / (values.size - 1) else 0f
                            val pts = values.mapIndexed { i, v -> Offset(i * step, size.height - (v / max * size.height).toFloat()) }
                            pts.zipWithNext().forEach { (a, b) -> drawLine(c, a, b, strokeWidth = 5f) }
                            pts.forEach { drawCircle(c, 6f, it, style = Stroke(3f)) }
                        }
                    }
                    bottomSpace()
                }
            }
        }
    }
}

@Composable
private fun Tile(label: String, value: String?) {
    DCard(Modifier.width(150.dp)) { Column {
        Text(value ?: "—", style = MaterialTheme.typography.headlineSmall)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    } }
}

// ------------------------------------------------------------ closes
@HiltViewModel
class ClosesVm @Inject constructor(cache: Cache, private val api: DialaApi) : LoadVm<Closes>(cache, Closes.serializer()) {
    val period = MutableStateFlow("month")
    override val cacheKey get() = "closes:${period.value}"
    override suspend fun fetch() = api.closes(period.value)
    fun set(p: String) { period.value = p; load() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClosesScreen(n: Nav, vm: ClosesVm = hiltViewModel()) {
    val st by vm.state.collectAsState()
    val period by vm.period.collectAsState()
    LaunchedEffect(Unit) { vm.load() }
    SubPage(stringResource(R.string.my_closes), n) {
        Column {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(16.dp, 8.dp)) {
                listOf("week" to R.string.this_week, "month" to R.string.this_month).forEachIndexed { i, (k, l) ->
                    SegmentedButton(period == k, { vm.set(k) }, SegmentedButtonDefaults.itemShape(i, 2)) { Text(stringResource(l)) }
                }
            }
            StateBox(st, onRefresh = { vm.load() }) { c ->
                ListScreen {
                    item { DCard { Column {
                        Text(pluralStringResource(R.plurals.closes_summary, c.bookings, c.bookings, Fmt.money(c.bookingValue)), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.commission, Fmt.money(c.commission)), style = MaterialTheme.typography.bodyLarge)
                        c.target?.achievedPct?.let { pct ->
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(progress = { (pct / 100).toFloat().coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                            Text(stringResource(R.string.target_achieved, pct.toInt(), c.target.bookings?.toInt()?.toString() ?: "—"), style = MaterialTheme.typography.bodyMedium)
                        }
                    } } }
                    c.items.forEach { b -> item { DCard { Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(Fmt.money(b.bookingValue) + (b.unit?.let { " · $it" } ?: ""), style = MaterialTheme.typography.titleMedium)
                            Text(Fmt.date(b.bookedOn), style = MaterialTheme.typography.bodyMedium)
                        }
                        StatusChip(if (b.cancelled) stringResource(R.string.cancelled) else stringResource(R.string.commission_short, Fmt.money(b.commissionAmount)), b.colour)
                    } } } }
                    bottomSpace()
                }
            }
        }
    }
}

// ------------------------------------------------------------ leaderboard
@HiltViewModel
class BoardVm @Inject constructor(cache: Cache, private val api: DialaApi) : LoadVm<Leaderboard>(cache, Leaderboard.serializer()) {
    override val cacheKey = "board"
    override suspend fun fetch() = api.leaderboard("week")
}

@Composable
fun LeaderboardScreen(n: Nav, vm: BoardVm = hiltViewModel()) {
    val st by vm.state.collectAsState()
    LaunchedEffect(Unit) { vm.load() }
    SubPage(stringResource(R.string.leaderboard), n) {
        val hidden = (st as? UiState.Failed)?.message?.contains("leaderboard", ignoreCase = true) == true
        if (hidden) app.diala.ui.components.EmptyState(stringResource(R.string.leaderboard_hidden))
        else StateBox(st, onRefresh = { vm.load() }) { b ->
            ListScreen {
                b.me?.let { me -> item { DCard { Text(stringResource(R.string.my_rank, me.rank, me.value.toInt()), style = MaterialTheme.typography.titleMedium) } } }
                b.rows.take(10).forEach { r -> item { DCard { Row {
                    Text("#${r.rank}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.width(48.dp))
                    Text(r.name, Modifier.weight(1f)); Text(r.value.toInt().toString(), style = MaterialTheme.typography.titleMedium)
                } } } }
                if (b.badges.isNotEmpty()) item { SectionTitle(stringResource(R.string.badges)); Text(b.badges.joinToString(" · "), Modifier.padding(horizontal = 16.dp)) }
                bottomSpace()
            }
        }
    }
}

// ------------------------------------------------------------ what is tracked
@HiltViewModel
class TrackedVm @Inject constructor(cache: Cache, private val api: DialaApi) : LoadVm<TrackingInfo>(cache, TrackingInfo.serializer()) {
    override val cacheKey = "tracked"
    override suspend fun fetch() = api.trackingInfo()
}

@Composable
fun TrackingInfoScreen(n: Nav, vm: TrackedVm = hiltViewModel()) {
    val st by vm.state.collectAsState()
    LaunchedEffect(Unit) { vm.load() }
    SubPage(stringResource(R.string.what_is_tracked), n) {
        StateBox(st, onRefresh = { vm.load() }) { t ->
            ListScreen {
                item { SectionTitle(stringResource(R.string.tracked)) }
                t.tracked.forEach { item { Row(Modifier.padding(16.dp, 4.dp)) { Icon(Icons.Filled.CheckCircle, null); Spacer(Modifier.width(8.dp)); Text(it) } } }
                item { SectionTitle(stringResource(R.string.not_tracked)) }
                t.notTracked.forEach { item { Row(Modifier.padding(16.dp, 4.dp)) { Icon(Icons.Filled.Cancel, null); Spacer(Modifier.width(8.dp)); Text(it) } } }
                item { DCard { Column {
                    Text(stringResource(R.string.work_sim_is, t.workSim ?: "—"))
                    Text(stringResource(if (t.workingHoursOnly) R.string.hours_only_yes else R.string.hours_only_no))
                    Text(stringResource(R.string.manager_sees), style = MaterialTheme.typography.bodyMedium)
                } } }
                t.consentText?.let { item { SectionTitle(stringResource(R.string.your_consent, listOfNotNull(t.consentVersion, t.consentAcceptedAt?.let { a -> Fmt.date(a) }).joinToString(", "))); DCard { Text(it) } } }
                bottomSpace()
            }
        }
    }
}

// ------------------------------------------------------------ phone health
data class LocalHealth(val pendingCalls: Int, val pendingRecordings: Int, val queued: Int, val lastSync: Long?, val lastHeartbeat: Long?,
                       val tamper: String?, val errors: String?, val items: Map<String, Boolean>)

@HiltViewModel
class HealthVm @Inject constructor(cache: Cache, private val api: DialaApi, private val db: AppDb, private val settings: Settings,
                                   private val engine: TrackingEngine, @ApplicationContext private val ctx: Context) :
    LoadVm<HealthChecklist>(cache, HealthChecklist.serializer()) {
    override val cacheKey = "health"
    override suspend fun fetch() = api.healthChecklist()
    val local = MutableStateFlow<LocalHealth?>(null)

    fun refreshLocal() = viewModelScope.launch {
        val hb = runCatching { engine.health() }.getOrNull()
        local.value = LocalHealth(db.calls().unsentNow(), db.recordings().pendingNow(), db.outbox().countNow(),
            settings.get(Settings.K.lastCallSync), settings.get(Settings.K.lastHeartbeat), settings.get(Settings.K.tamperFlags),
            settings.get(Settings.K.lastErrors), mapOf(
                "call_log" to (hb?.permissions?.get("call_log") == true), "storage" to (hb?.permissions?.get("storage") == true),
                "battery" to (hb?.batteryOptimisationOff == true), "recorder" to (hb?.recorderEnabled == true),
                "work_sim" to (hb?.workSimPresent == true), "autostart" to (hb?.autostartOk == true)))
    }

    fun syncNow() = viewModelScope.launch { engine.runCycle(heartbeat = true, reason = "sync-now"); refreshLocal(); load() }
}

@Composable
fun PhoneHealthScreen(n: Nav, vm: HealthVm = hiltViewModel()) {
    val st by vm.state.collectAsState()
    val local by vm.local.collectAsState()
    LaunchedEffect(Unit) { vm.load(); vm.refreshLocal() }
    SubPage(stringResource(R.string.phone_health), n) {
        StateBox(st, onRefresh = { vm.load(); vm.refreshLocal() }) { h ->
            ListScreen {
                item { DCard { Column {
                    StatusChip(stringResource(R.string.health_status), h.colour, h.colourReason)
                    h.captureRate7d?.let { Text(stringResource(R.string.capture_rate, (it * if (it <= 1) 100 else 1).toInt())) }
                    if (h.tamperFlags.isNotEmpty()) Text(stringResource(R.string.tamper_flags, h.tamperFlags.joinToString()), color = MaterialTheme.colorScheme.error)
                } } }
                local?.let { l -> item { DCard { Column {
                    Text(stringResource(R.string.last_sync, l.lastSync?.let { Fmt.dateTime(java.time.Instant.ofEpochMilli(it).toString()) } ?: "—"))
                    Text(stringResource(R.string.pending_counts, l.pendingCalls, l.pendingRecordings, l.queued))
                    Spacer(Modifier.height(8.dp))
                    Button({ vm.syncNow() }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.sync_now)) }
                } } } }
                item { SectionTitle(stringResource(R.string.on_this_phone)) }
                local?.items?.forEach { (k, ok) -> item { Row(Modifier.padding(16.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (ok) Icons.Filled.CheckCircle else Icons.Filled.Cancel, null,
                        tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    Spacer(Modifier.width(8.dp)); Text(healthLabel(k))
                } } }
                item { SectionTitle(stringResource(R.string.server_view)) }
                h.items.forEach { i -> item { Row(Modifier.padding(16.dp, 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (i.ok) Icons.Filled.CheckCircle else Icons.Filled.Cancel, null,
                        tint = if (i.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    Spacer(Modifier.width(8.dp)); Text(i.item)
                } } }
                item { OutlinedButton({ n.to(Routes.SETTINGS) }, Modifier.padding(16.dp)) { Text(stringResource(R.string.redo_setup_hint)) } }
                bottomSpace()
            }
        }
    }
}

@Composable
private fun healthLabel(k: String) = stringResource(when (k) {
    "call_log" -> R.string.chk_phone; "storage" -> R.string.chk_files; "battery" -> R.string.chk_battery
    "recorder" -> R.string.chk_recorder; "work_sim" -> R.string.work_sim_present; else -> R.string.chk_autostart
})

// ------------------------------------------------------------ settings
@HiltViewModel
class SettingsVm @Inject constructor(private val settings: Settings, @ApplicationContext private val ctx: Context) : ViewModel() {
    fun redoSetup(done: () -> Unit) = viewModelScope.launch {
        settings.set(Settings.K.setupPassed, false); settings.set(Settings.K.workSubId, null); Work.now(ctx); done()
    }
}

@Composable
fun SettingsScreen(n: Nav, onLogout: () -> Unit, onRedoSetup: () -> Unit, vm: SettingsVm = hiltViewModel()) {
    SubPage(stringResource(R.string.settings), n) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.language), style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton({ setLanguage("en") }, Modifier.heightIn(min = 48.dp)) { Text("English") }
                FilledTonalButton({ setLanguage("hi") }, Modifier.heightIn(min = 48.dp)) { Text("हिन्दी") }
            }
            Text(stringResource(R.string.about), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.version_is, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE))
            Text(stringResource(R.string.tagline)); Text(stringResource(R.string.tagline_hi))
            OutlinedButton({ vm.redoSetup(onRedoSetup) }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.redo_setup)) }
            Button(onLogout, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.logout)) }
        }
    }
}
