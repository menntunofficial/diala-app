package app.diala.ui.leads

import app.diala.ui.components.codeLabel
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import app.diala.R
import app.diala.data.net.DialaApi
import app.diala.data.net.LeadDetail
import app.diala.data.net.api
import app.diala.data.repo.Actions
import app.diala.data.repo.Cache
import app.diala.data.repo.ConfigRepo
import app.diala.data.repo.SubmitResult
import app.diala.ui.components.DCard
import app.diala.ui.components.Dot
import app.diala.ui.components.Fmt
import app.diala.ui.components.ListScreen
import app.diala.ui.components.SectionTitle
import app.diala.ui.components.StateBox
import app.diala.ui.components.StatusChip
import app.diala.ui.components.TempChip
import app.diala.ui.components.bottomSpace
import app.diala.ui.main.LoadVm
import app.diala.ui.main.Nav
import app.diala.ui.main.Routes
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import javax.inject.Inject

@HiltViewModel
class LeadDetailVm @Inject constructor(
    cache: Cache, private val api: DialaApi, private val actions: Actions, val configRepo: ConfigRepo,
    @ApplicationContext private val ctx: Context,
) : LoadVm<LeadDetail>(cache, LeadDetail.serializer()) {
    var leadId: String = ""
    override val cacheKey get() = "lead:$leadId"
    override suspend fun fetch() = api.lead(leadId)

    val playing = MutableStateFlow<String?>(null)
    private var player: ExoPlayer? = null

    /** Streams a 15-minute pre-signed URL; nothing is cached on disk. */
    fun play(callId: String, onError: (String) -> Unit) = viewModelScope.launch {
        if (playing.value == callId) { player?.pause(); playing.value = null; return@launch }
        try {
            val url = api { api.recordingUrl(callId) }.url
            val p = player ?: ExoPlayer.Builder(ctx).build().also { player = it }
            p.setMediaItem(MediaItem.fromUri(url)); p.prepare(); p.play()
            p.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) playing.value = null }
            })
            playing.value = callId
        } catch (e: Exception) { onError(e.message ?: "") }
    }

    fun patch(fields: Map<String, JsonElement>, done: (SubmitResult) -> Unit) = viewModelScope.launch {
        val r = actions.updateLead(leadId, JsonObject(fields)); done(r); if (r is SubmitResult.Sent) load()
    }
    fun note(text: String, done: (SubmitResult) -> Unit) = viewModelScope.launch { val r = actions.note(leadId, text); done(r); if (r is SubmitResult.Sent) load() }

    override fun onCleared() { player?.release(); player = null }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LeadDetailScreen(n: Nav, leadId: String, snack: SnackbarHostState, vm: LeadDetailVm = hiltViewModel()) {
    vm.leadId = leadId
    val st by vm.state.collectAsState()
    val cfg by vm.configRepo.config.collectAsState()
    val playing by vm.playing.collectAsState()
    val scope = rememberCoroutineScope()
    var statusOpen by remember { mutableStateOf(false) }
    var lostFor by remember { mutableStateOf(false) }
    var noteOpen by remember { mutableStateOf(false) }
    var editOpen by remember { mutableStateOf(false) }
    val saved = stringResource(R.string.saved); val queued = stringResource(R.string.saved_offline)
    fun report(r: SubmitResult) = scope.launch {
        snack.showSnackbar(when (r) { is SubmitResult.Sent -> saved; SubmitResult.Queued -> queued; is SubmitResult.Rejected -> r.error.message })
    }
    LaunchedEffect(leadId) { vm.load() }

    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(R.string.lead)) }, navigationIcon = { IconButton({ n.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } },
            actions = { IconButton({ editOpen = true }) { Icon(Icons.Filled.Edit, stringResource(R.string.edit)) } })
    }) { pad ->
        StateBox(st, onRefresh = { vm.load() }, modifier = Modifier.padding(pad)) { d ->
            val l = d.lead
            ListScreen {
                item {
                    DCard {
                        Column {
                            Text(l.name ?: l.phone, style = MaterialTheme.typography.titleLarge)
                            Text(l.phone, style = MaterialTheme.typography.bodyLarge)
                            l.altPhone?.let { Text(it) }
                            Spacer(Modifier.padding(3.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                StatusChip(l.status, if (l.hotFlag) "purple" else l.colour, l.colourReason)
                                TempChip(l.temperature)
                                if (l.isShared) StatusChip(stringResource(R.string.shared), "grey")
                            }
                            val facts = listOfNotNull(
                                cfg?.projects?.firstOrNull { it.id == l.projectId }?.name,
                                Fmt.budget(l.budgetMin, l.budgetMax), l.bhk?.let { "$it BHK" }, l.purpose, l.locationPref, l.source,
                            )
                            if (facts.isNotEmpty()) Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
                            l.bestTimeToCall?.let { Text(stringResource(R.string.best_time, it), style = MaterialTheme.typography.bodyMedium) }
                            l.nextFollowupAt?.let { Text(stringResource(R.string.next_followup, Fmt.dateTime(it)), style = MaterialTheme.typography.bodyMedium) }
                            l.lostReason?.let { Text(stringResource(R.string.lost_reason_is, it), style = MaterialTheme.typography.bodyMedium) }
                        }
                    }
                }
                item {
                    FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ n.call(l.phone, l.id) }, Modifier.heightIn(min = 48.dp)) { Icon(Icons.Filled.Call, null); Spacer(Modifier.width(4.dp)); Text(stringResource(R.string.call)) }
                        FilledTonalButton({ n.to(Routes.followup(l.id)) }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.add_followup)) }
                        FilledTonalButton({ statusOpen = true }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.change_status)) }
                        FilledTonalButton({ noteOpen = true }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.add_note)) }
                        FilledTonalButton({ n.to(Routes.bookVisit(l.id)) }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.book_visit)) }
                    }
                    Box(Modifier.padding(horizontal = 16.dp)) {
                        DropdownMenu(statusOpen, { statusOpen = false }) {
                            cfg?.leadStatuses?.forEach { s ->
                                DropdownMenuItem({ Row(verticalAlignment = Alignment.CenterVertically) { Dot(s.colour); Spacer(Modifier.width(8.dp)); Text(s.name) } }, {
                                    statusOpen = false
                                    if (s.name == "Lost") lostFor = true else vm.patch(mapOf("status" to JsonPrimitive(s.name))) { report(it) }
                                })
                            }
                            listOf("hot", "warm", "cold").forEach { t -> DropdownMenuItem({ Text(stringResource(R.string.set_temp, t)) }, {
                                statusOpen = false; vm.patch(mapOf("temperature" to JsonPrimitive(t))) { report(it) }
                            }) }
                        }
                    }
                }
                item { SectionTitle(stringResource(R.string.timeline)) }
                d.items.forEach { item { TimelineItem(it, playing, onPlay = { id -> vm.play(id) { m -> scope.launch { snack.showSnackbar(m) } } }) } }
                bottomSpace()
            }
            if (lostFor) ChoiceDialog(stringResource(R.string.lost_reason), cfg?.lostReasons.orEmpty().ifEmpty {
                listOf("Budget", "Location", "Already bought", "Not interested", "Not reachable", "Fake lead") }, onDismiss = { lostFor = false }) { reason ->
                lostFor = false
                vm.patch(mapOf("status" to JsonPrimitive("Lost"), "lost_reason" to JsonPrimitive(reason))) { report(it) }
            }
            if (noteOpen) TextDialog(stringResource(R.string.add_note), "", onDismiss = { noteOpen = false }) { t -> noteOpen = false; vm.note(t) { report(it) } }
            if (editOpen) EditLeadDialog(l, onDismiss = { editOpen = false }) { fields -> editOpen = false; vm.patch(fields) { report(it) } }
        }
    }
}

private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull

@Composable
private fun TimelineItem(it: JsonObject, playing: String?, onPlay: (String) -> Unit) {
    val type = it.s("type") ?: return
    DCard {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(timelineTitle(type, it), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(Fmt.dateTime(it.s("at")), style = MaterialTheme.typography.bodyMedium)
            }
            it.s("user")?.let { u -> Text(u, style = MaterialTheme.typography.bodyMedium) }
            when (type) {
                "call" -> {
                    val dur = (it["duration_seconds"] as? JsonPrimitive)?.intOrNull ?: 0
                    Text(listOfNotNull(codeLabel(it.s("direction")), Fmt.talk(dur), it.s("result_tag")).joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                    it.s("summary")?.let { s -> Text("${stringResource(R.string.diala_ai)}: $s", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp)) }
                    it.s("next_step")?.let { s -> Text(stringResource(R.string.next_step, s), style = MaterialTheme.typography.bodyMedium) }
                    val id = it.s("id")
                    if (it.s("recording_url_endpoint") != null && id != null) OutlinedButton({ onPlay(id) }, Modifier.heightIn(min = 48.dp)) {
                        Icon(if (playing == id) Icons.Filled.Pause else Icons.Filled.PlayArrow, null)
                        Text(stringResource(if (playing == id) R.string.pause else R.string.play_recording))
                    }
                }
                "note" -> (it.s("body") ?: (it["payload"] as? JsonObject)?.s("body"))?.let { b -> Text(b) }
                "followup" -> Text(listOfNotNull(codeLabel(it.s("followup_type")), codeLabel(it.s("status")), it.s("note")).joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                else -> (it["payload"] as? JsonObject)?.let { p ->
                    // owner_change shows only the new owner's name; its reason is an internal code.
                    val text = (if (type == "owner_change") listOfNotNull(p.s("to_name"))
                        else listOfNotNull(p.s("to_name"), codeLabel(p.s("outcome")), p.s("note"), p.s("source"), codeLabel(p.s("status"))))
                        .joinToString(" · ")
                    if (text.isNotBlank()) Text(text, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun timelineTitle(type: String, it: JsonObject): String = when (type) {
    "call" -> stringResource(R.string.tl_call)
    "note" -> stringResource(R.string.tl_note)
    "followup" -> stringResource(R.string.tl_followup, Fmt.dateTime(it.s("at")))
    "followup_done" -> stringResource(R.string.tl_followup_done)
    "followup_rescheduled" -> stringResource(R.string.tl_rescheduled)
    "owner_change" -> stringResource(R.string.tl_owner)
    "created" -> stringResource(R.string.tl_created)
    "site_visit" -> stringResource(R.string.tl_visit)
    "booking" -> stringResource(R.string.tl_booking)
    "shared" -> stringResource(R.string.tl_shared)
    else -> type.replace('_', ' ').replaceFirstChar { c -> c.uppercase() }
}

@Composable
fun ChoiceDialog(title: String, options: List<String>, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, confirmButton = {}, dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
        title = { Text(title) }, text = {
            Column { options.forEach { o -> TextButton({ onPick(o) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(o) } } }
        })
}

@Composable
fun TextDialog(title: String, initial: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var t by remember { mutableStateOf(initial) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) },
        text = { OutlinedTextField(t, { t = it }, Modifier.fillMaxWidth(), minLines = 3) },
        confirmButton = { TextButton({ onOk(t.trim()) }, enabled = t.isNotBlank()) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } })
}

@Composable
private fun EditLeadDialog(l: app.diala.data.net.Lead, onDismiss: () -> Unit, onSave: (Map<String, JsonElement>) -> Unit) {
    var name by remember { mutableStateOf(l.name ?: "") }
    var alt by remember { mutableStateOf(l.altPhone ?: "") }
    var budget by remember { mutableStateOf(l.budgetMax?.let { (it / 100_000).toString().removeSuffix(".0") } ?: "") }
    var bhk by remember { mutableStateOf(l.bhk ?: "") }
    var loc by remember { mutableStateOf(l.locationPref ?: "") }
    var purpose by remember { mutableStateOf(l.purpose ?: "") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(R.string.edit_lead)) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.name)) }, singleLine = true)
            OutlinedTextField(alt, { alt = it }, label = { Text(stringResource(R.string.alt_phone)) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
            OutlinedTextField(budget, { budget = it }, label = { Text(stringResource(R.string.budget_lakh)) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            OutlinedTextField(bhk, { bhk = it }, label = { Text(stringResource(R.string.bhk)) }, singleLine = true)
            OutlinedTextField(loc, { loc = it }, label = { Text(stringResource(R.string.location_pref)) }, singleLine = true)
            OutlinedTextField(purpose, { purpose = it }, label = { Text(stringResource(R.string.purpose)) }, singleLine = true)
        }
    }, confirmButton = { TextButton({
        val m = mutableMapOf<String, JsonElement>()
        fun put(k: String, v: String, old: String?) { if (v.trim() != (old ?: "")) m[k] = JsonPrimitive(v.trim().ifBlank { null }) }
        put("name", name, l.name); put("alt_phone", alt, l.altPhone); put("bhk", bhk, l.bhk); put("location_pref", loc, l.locationPref); put("purpose", purpose, l.purpose)
        budget.toDoubleOrNull()?.let { b -> if (b * 100_000 != l.budgetMax) m["budget_max"] = JsonPrimitive(b * 100_000) }
        onSave(m)
    }) { Text(stringResource(R.string.save)) } }, dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } })
}

@Composable
private fun Box(modifier: Modifier, content: @Composable () -> Unit) = androidx.compose.foundation.layout.Box(modifier) { content() }
