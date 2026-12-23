package app.diala.ui.calendar

import app.diala.ui.components.codeLabel
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.viewModelScope
import app.diala.R
import app.diala.data.net.CalendarEvent
import app.diala.data.net.CalendarOut
import app.diala.data.net.DialaApi
import app.diala.data.repo.Actions
import app.diala.data.repo.Cache
import app.diala.data.repo.SubmitResult
import app.diala.ui.components.DCard
import app.diala.ui.components.DateTimeField
import app.diala.ui.components.EmptyState
import app.diala.ui.components.Fmt
import app.diala.ui.components.ListScreen
import app.diala.ui.components.SectionTitle
import app.diala.ui.components.StateBox
import app.diala.ui.components.StatusChip
import app.diala.ui.components.bottomSpace
import app.diala.ui.main.LoadVm
import app.diala.ui.main.Nav
import app.diala.ui.main.Routes
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class CalendarVm @Inject constructor(cache: Cache, private val api: DialaApi, private val actions: Actions) :
    LoadVm<CalendarOut>(cache, CalendarOut.serializer()) {
    val view = MutableStateFlow("week")
    val on = MutableStateFlow(LocalDate.now())
    override val cacheKey get() = "cal:${view.value}:${on.value}"
    override suspend fun fetch() = api.calendar(view.value, on.value.toString())

    fun setView(v: String) { view.value = v; load() }
    fun shift(dir: Int) {
        on.value = when (view.value) { "day" -> on.value.plusDays(dir.toLong()); "month" -> on.value.plusMonths(dir.toLong()); else -> on.value.plusWeeks(dir.toLong()) }
        load()
    }
    fun complete(id: String, done: (SubmitResult) -> Unit) = viewModelScope.launch { done(actions.complete(id)); load() }
    fun reschedule(id: String, at: String, done: (SubmitResult) -> Unit) = viewModelScope.launch { done(actions.reschedule(id, at)); load() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarScreen(n: Nav, snack: SnackbarHostState, vm: CalendarVm = hiltViewModel()) {
    val st by vm.state.collectAsState()
    val view by vm.view.collectAsState()
    val on by vm.on.collectAsState()
    val scope = rememberCoroutineScope()
    var reschedule by remember { mutableStateOf<CalendarEvent?>(null) }
    val saved = stringResource(R.string.saved); val queued = stringResource(R.string.saved_offline)
    fun report(r: SubmitResult) = scope.launch {
        snack.showSnackbar(when (r) { is SubmitResult.Sent -> saved; SubmitResult.Queued -> queued; is SubmitResult.Rejected -> r.error.message })
    }
    LaunchedEffect(Unit) { vm.load() }
    Column {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(16.dp, 8.dp)) {
            listOf("day" to R.string.day, "week" to R.string.week, "month" to R.string.month).forEachIndexed { i, (k, l) ->
                SegmentedButton(view == k, { vm.setView(k) }, SegmentedButtonDefaults.itemShape(i, 3)) { Text(stringResource(l)) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ vm.shift(-1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.previous)) }
            Text(on.format(DateTimeFormatter.ofPattern(if (view == "month") "MMMM yyyy" else "d MMM yyyy", Locale.getDefault())),
                style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            IconButton({ vm.shift(1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.next)) }
        }
        StateBox(st, onRefresh = { vm.load() }) { cal ->
            val byDay = cal.events.sortedBy { it.at }.groupBy { Fmt.parse(it.at)?.toLocalDate() }
            ListScreen {
                if (cal.events.isEmpty()) item { EmptyState(stringResource(R.string.calendar_empty)) }
                byDay.forEach { (day, events) ->
                    item { SectionTitle(day?.format(DateTimeFormatter.ofPattern("EEEE, d MMM", Locale.getDefault())) ?: "") }
                    events.forEach { e -> item(e.kind + e.id) { EventCard(e, n, onDone = { vm.complete(e.id) { report(it) } }, onReschedule = { reschedule = e }) } }
                }
                bottomSpace()
            }
        }
    }
    reschedule?.let { e ->
        var at by remember(e.id) { mutableStateOf<String?>(e.at) }
        AlertDialog(onDismissRequest = { reschedule = null }, title = { Text(stringResource(R.string.reschedule)) },
            text = { DateTimeField(stringResource(R.string.new_time), at, { at = it }) },
            confirmButton = { TextButton({ at?.let { vm.reschedule(e.id, it) { r -> report(r) } }; reschedule = null }, enabled = at != null) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton({ reschedule = null }) { Text(stringResource(R.string.cancel)) } })
    }
}

@Composable
private fun EventCard(e: CalendarEvent, n: Nav, onDone: () -> Unit, onReschedule: () -> Unit) {
    val isVisit = e.kind == "site_visit" || e.type == "site_visit" && e.kind != "followup"
    DCard(onClick = e.leadId?.let { id -> { n.to(Routes.lead(id)) } }) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(Fmt.time(e.at), style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.width(10.dp))
                Text(e.leadName ?: e.leadPhone ?: "", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StatusChip(stringResource(if (isVisit) R.string.site_visit else R.string.followup) + (codeLabel(e.status ?: e.outcome)?.let { " · $it" } ?: ""), e.colour, e.colourReason)
            }
            e.note?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                if (isVisit && e.checkinAt == null && e.outcome == null)
                    FilledTonalButton({ n.to(Routes.checkin(e.id)) }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.check_in_visit)) }
                if (!isVisit && e.status != "done_on_time" && e.status != "done_late" && e.status != "cancelled") {
                    FilledTonalButton(onDone, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.mark_done)) }
                    TextButton(onReschedule, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.reschedule)) }
                }
                e.leadPhone?.let { p -> TextButton({ n.call(p, e.leadId) }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.call)) } }
            }
        }
    }
}

