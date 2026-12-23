package app.diala.ui.main

import android.annotation.SuppressLint
import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.viewModelScope
import app.diala.R
import app.diala.data.local.AppDb
import app.diala.data.local.Settings
import app.diala.data.net.DialaApi
import app.diala.data.net.MyDay
import app.diala.data.net.TodoItem
import app.diala.data.repo.Actions
import app.diala.data.repo.Cache
import app.diala.data.repo.SubmitResult
import app.diala.ui.components.DCard
import app.diala.ui.components.EmptyState
import app.diala.ui.components.Fmt
import app.diala.ui.components.ListScreen
import app.diala.ui.components.Ring
import app.diala.ui.components.SectionTitle
import app.diala.ui.components.StateBox
import app.diala.ui.components.StatusChip
import app.diala.ui.components.TempChip
import app.diala.ui.components.bottomSpace
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.LocalDate
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class MyDayVm @Inject constructor(
    cache: Cache, private val api: DialaApi, db: AppDb, private val actions: Actions,
    val settings: Settings, @ApplicationContext private val ctx: Context,
) : LoadVm<MyDay>(cache, MyDay.serializer()) {
    override val cacheKey = "my_day"
    override suspend fun fetch() = api.myDay()
    val pendingOutcomes = db.calls().pendingOutcomes(System.currentTimeMillis() - 24 * 3600_000)
    val pendingSync = db.outbox().count()
    val checkinAt = settings.watch(Settings.K.checkinAt)
    val checkoutAt = settings.watch(Settings.K.checkoutAt)
    val attendanceDate = settings.watch(Settings.K.attendanceDate)

    @SuppressLint("MissingPermission")
    fun checkIn(onDone: (SubmitResult) -> Unit) = viewModelScope.launch {
        val loc = runCatching { app.diala.tracking.Phone.currentLocation(ctx) }.getOrNull()
        onDone(actions.checkIn(loc?.latitude, loc?.longitude))
    }
    fun checkOut(onDone: (SubmitResult) -> Unit) = viewModelScope.launch { onDone(actions.checkOut()) }
}

@Composable
fun MyDayScreen(n: Nav, snack: SnackbarHostState, vm: MyDayVm = hiltViewModel()) {
    val st by vm.state.collectAsState()
    val pending by vm.pendingOutcomes.collectAsState(emptyList())
    val queued by vm.pendingSync.collectAsState(0)
    val checkin by vm.checkinAt.collectAsState(null)
    val checkout by vm.checkoutAt.collectAsState(null)
    val attDate by vm.attendanceDate.collectAsState(null)
    val scope = rememberCoroutineScope()
    val hindi = Locale.getDefault().language == "hi"
    val savedMsg = stringResource(R.string.saved)
    val queuedMsg = stringResource(R.string.saved_offline)
    LaunchedEffect(Unit) { vm.load() }
    fun report(r: SubmitResult) = scope.launch {
        snack.showSnackbar(when (r) { is SubmitResult.Sent -> savedMsg; SubmitResult.Queued -> queuedMsg; is SubmitResult.Rejected -> r.error.message })
    }

    StateBox(st, onRefresh = { vm.load() }) { d ->
        ListScreen {
            // Greeting is built on the phone so it fits the time of day and the chosen language.
            item {
                val hour = java.time.LocalTime.now().hour
                Text(stringResource(when { hour < 12 -> R.string.greet_morning; hour < 17 -> R.string.greet_afternoon; else -> R.string.greet_evening }),
                    style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(16.dp, 12.dp, 16.dp, 0.dp))
            }
            item { ProgressStrip(d) }
            if (queued > 0) item { Text(pluralStringResource(R.plurals.waiting_to_sync, queued, queued), style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp)) }
            item {
                val today = LocalDate.now().toString()
                val checkedIn = attDate == today && checkin != null
                DCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.attendance), style = MaterialTheme.typography.titleMedium)
                            Text(when {
                                checkedIn && checkout != null -> stringResource(R.string.checked_out_at, Fmt.time(checkout))
                                checkedIn -> stringResource(R.string.checked_in_at, Fmt.time(checkin))
                                else -> stringResource(R.string.not_checked_in)
                            }, style = MaterialTheme.typography.bodyMedium)
                        }
                        if (!checkedIn) Button({ vm.checkIn { report(it) } }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.check_in)) }
                        else if (checkout == null) FilledTonalButton({ vm.checkOut { report(it) } }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.check_out)) }
                    }
                }
            }
            d.banners.forEach { b -> item { DCard(onClick = b.leadId?.let { id -> { n.to(Routes.lead(id)) } }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusChip(stringResource(R.string.diala), b.colour ?: "yellow")
                    Spacer(Modifier.width(8.dp)); Text(b.message, style = MaterialTheme.typography.bodyMedium)
                }
            } } }
            d.morningPlan?.let { item { VoiceCard(stringResource(R.string.morning_plan), it) } }
            d.eveningSummary?.let { item { VoiceCard(stringResource(R.string.evening_summary), it) } }
            if (pending.isNotEmpty()) {
                item { SectionTitle(stringResource(R.string.outcome_pending)) }
                pending.forEach { c -> item {
                    DCard(onClick = { n.shell.openSheet(c.callId!!, c.number, c.leadId) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(c.number, style = MaterialTheme.typography.titleMedium)
                                Text(stringResource(R.string.outcome_pending_row, Fmt.ago(java.time.Instant.ofEpochMilli(c.startedAt).toString(), hindi) ?: ""),
                                    style = MaterialTheme.typography.bodyMedium)
                            }
                            Icon(Icons.Filled.EditNote, stringResource(R.string.log_outcome))
                        }
                    }
                } }
            }
            item { SectionTitle(stringResource(R.string.todo)) }
            val todo = d.todo.sortedWith(compareBy({ if (it.colour == "red") 0 else 1 }, { it.priority }))
            if (todo.isEmpty()) item { EmptyState(stringResource(R.string.todo_empty)) }
            todo.forEach { t -> item { TodoRow(t, n, hindi) } }
            bottomSpace()
        }
    }
}

@Composable
private fun ProgressStrip(d: MyDay) {
    val p = d.progress
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val target = p.callsTarget?.takeIf { it > 0 }
        Ring(if (target != null) (p.callsMade / target).toFloat() else 0f, "${p.callsMade}",
            stringResource(R.string.ring_calls, target?.toInt()?.toString() ?: "—"), p.colour)
        Ring(if (p.callsMade > 0) p.connected.toFloat() / p.callsMade else 0f, "${p.connected}", stringResource(R.string.ring_connected), p.colour)
        Ring(minOf(1f, p.talkSeconds / 7200f), Fmt.talk(p.talkSeconds), stringResource(R.string.ring_talk), p.colour)
        Ring(if (p.followupsDue > 0) p.followupsDone.toFloat() / p.followupsDue else 1f, "${p.followupsDone}/${p.followupsDue}",
            stringResource(R.string.ring_followups), if (p.followupsDone >= p.followupsDue) "green" else "yellow")
        p.siteVisitsToday?.let { Ring(if (it > 0) 1f else 0f, "$it", stringResource(R.string.ring_visits), "blue") }
    }
    p.nudge?.let { StatusChip(nudgeText(it), p.colour, p.colourReason, Modifier.padding(horizontal = 16.dp)) }
}

@Composable
private fun TodoRow(t: TodoItem, n: Nav, hindi: Boolean) {
    val name = t.lead?.name ?: t.lead?.phone ?: t.phone ?: ""
    val why = when (t.kind) {
        "overdue_followup" -> stringResource(R.string.why_overdue)
        "followup", "today_followup" -> stringResource(R.string.why_followup, Fmt.time(t.dueAt ?: t.at))
        "missed_call" -> stringResource(R.string.why_missed, t.waitingMinutes ?: 0)
        "callback" -> stringResource(R.string.why_callback)
        "new_lead" -> stringResource(R.string.why_new_lead)
        else -> t.kind.replace('_', ' ')
    }
    DCard(onClick = t.lead?.id?.let { id -> { n.to(Routes.lead(id)) } }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.padding(2.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusChip(why, t.colour, t.colourReason)
                    TempChip(t.lead?.temperature)
                }
                t.lead?.bestTimeToCall?.let { Text(stringResource(R.string.best_time, it), style = MaterialTheme.typography.bodyMedium) }
            }
            val number = t.lead?.phone ?: t.phone
            if (number != null) FilledTonalButton({ n.call(number, t.lead?.id) }, Modifier.heightIn(min = 48.dp)) {
                Icon(Icons.Filled.Call, null); Spacer(Modifier.width(4.dp)); Text(stringResource(R.string.call))
            }
        }
    }
}

/** Diala's morning plan / evening summary: voice line + stats sections. */
@Composable
fun VoiceCard(title: String, obj: JsonObject) {
    DCard {
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium)
            (obj["voice"] as? JsonPrimitive)?.contentOrNull?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
            (obj["sections"] as? JsonArray)?.forEach { sec ->
                val s = sec as? JsonObject ?: return@forEach
                (s["title"] as? JsonPrimitive)?.contentOrNull?.let { Text(it, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp)) }
                when (val items = s["items"]) {
                    is JsonObject -> items.forEach { (k, v) -> Text("$k: ${(v as? JsonPrimitive)?.contentOrNull ?: v}", style = MaterialTheme.typography.bodyMedium) }
                    is JsonArray -> items.forEach { v -> Text("• " + ((v as? JsonPrimitive)?.contentOrNull ?: (v as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull ?: v.toString()),
                        style = MaterialTheme.typography.bodyMedium) }
                    else -> {}
                }
            }
        }
    }
}


/** The server's nudge is English ("You're 12 calls behind target, 3 hours left"); show it in the app's language. */
@Composable
private fun nudgeText(server: String): String {
    val n = Regex("\\d+").findAll(server).map { it.value.toInt() }.toList()
    return if (n.size == 2) pluralStringResource(R.plurals.behind_target, n[0], n[0], n[1]) else server
}
