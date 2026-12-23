package app.diala.ui.aftercall

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.diala.R
import app.diala.data.local.AppDb
import app.diala.data.net.AiSuggestion
import app.diala.data.net.ApiException
import app.diala.data.net.DialaApi
import app.diala.data.net.OutcomeIn
import app.diala.data.repo.Actions
import app.diala.data.repo.ConfigRepo
import app.diala.data.repo.SubmitResult
import app.diala.tracking.EndedCall
import app.diala.ui.components.DateTimeField
import app.diala.ui.components.Fmt
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.io.IOException
import javax.inject.Inject

/** The form. "Suggested" fields remember whether the telecaller has touched them (AI never overwrites). */
data class Form(
    val resultTag: String? = null, val status: String? = null, val temperature: String? = null,
    val followupAt: String? = null, val followupType: String = "call", val note: String = "", val lostReason: String? = null,
    val touched: Set<String> = emptySet(), val accepted: Map<String, JsonElement> = emptyMap(),
)

enum class AiState { Waiting, Ready, None, NotOnPlan }

@HiltViewModel
class AfterCallVm @Inject constructor(
    private val api: DialaApi, private val db: AppDb, private val actions: Actions, val configRepo: ConfigRepo,
) : ViewModel() {
    val form = MutableStateFlow(Form())
    val ai = MutableStateFlow<AiSuggestion?>(null)
    val aiState = MutableStateFlow(AiState.Waiting)
    val saving = MutableStateFlow(false)
    val direction = MutableStateFlow<String?>(null)
    private var poll: Job? = null
    private var callId = ""

    fun start(c: EndedCall) {
        if (callId == c.callId) return
        callId = c.callId
        viewModelScope.launch {
            val call = db.calls().byCallId(c.callId)
            direction.value = call?.direction
            val default = when {
                call == null -> null
                call.direction == "missed" -> "Missed"
                call.duration > 0 -> "Connected"
                else -> "Not answered"
            }
            form.value = form.value.copy(resultTag = form.value.resultTag ?: default)
        }
        poll = viewModelScope.launch {
            val cfg = runCatching { configRepo.current() }.getOrNull()
            val every = (cfg?.aiPoll?.intervalSeconds ?: 5) * 1000L
            val until = System.currentTimeMillis() + (cfg?.aiPoll?.maxSeconds ?: 120) * 1000L
            while (isActive && System.currentTimeMillis() < until) {
                try {
                    val r = api.aiSuggestion(c.callId)
                    val body = r.body()
                    when {
                        r.code() == 402 -> { aiState.value = AiState.NotOnPlan; return@launch }
                        r.code() == 200 && body?.available == true && body.suggestion != null -> { apply(body.suggestion); return@launch }
                        r.code() == 200 && body?.available == false && body.status !in listOf("queued", "processing", "not_eligible", null) -> {
                            aiState.value = AiState.None; return@launch
                        }
                    }
                } catch (_: IOException) { } catch (_: ApiException) { }
                delay(every)
            }
            if (aiState.value == AiState.Waiting) aiState.value = AiState.None
        }
    }

    /** Fill only fields the telecaller hasn't touched. */
    private fun apply(s: AiSuggestion) {
        ai.value = s; aiState.value = AiState.Ready
        val f = form.value
        form.value = f.copy(
            resultTag = if ("resultTag" in f.touched) f.resultTag else s.suggestedResultTag ?: f.resultTag,
            status = if ("status" in f.touched) f.status else s.status ?: f.status,
            temperature = if ("temperature" in f.touched) f.temperature else s.temperature ?: f.temperature,
            followupAt = if ("followupAt" in f.touched) f.followupAt else s.nextFollowupAt ?: f.followupAt,
            followupType = if (s.siteVisitRequestedAt != null && "followupAt" !in f.touched) "site_visit" else f.followupType,
        )
    }

    fun edit(field: String, change: (Form) -> Form) { form.value = change(form.value).let { it.copy(touched = it.touched + field) } }
    fun accept(k: String, v: JsonElement) { form.value = form.value.copy(accepted = form.value.accepted + (k to v)) }

    fun save(done: (SubmitResult) -> Unit) = viewModelScope.launch {
        val f = form.value
        saving.value = true
        try {
            done(actions.outcome(callId, OutcomeIn(f.resultTag, f.status, f.temperature, f.lostReason, f.followupAt,
                f.followupType, f.note.ifBlank { null }, f.accepted.ifEmpty { null })))
        } finally { saving.value = false; poll?.cancel() }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AfterCallSheet(call: EndedCall, onDismiss: () -> Unit, snack: SnackbarHostState, vm: AfterCallVm = hiltViewModel(key = call.callId)) {
    LaunchedEffect(call.callId) { vm.start(call) }
    val f by vm.form.collectAsState()
    val ai by vm.ai.collectAsState()
    val aiState by vm.aiState.collectAsState()
    val saving by vm.saving.collectAsState()
    val cfg by vm.configRepo.config.collectAsState()
    val dir by vm.direction.collectAsState()
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val saved = stringResource(R.string.saved); val queued = stringResource(R.string.saved_offline)
    val systemOnly = setOf("Short call", "Missed", "Callback not returned", "Callback returned late") // set by the server, not the telecaller
    val tags = cfg?.resultTags?.filter { it !in systemOnly }?.ifEmpty { null } ?: listOf("Connected", "Not answered", "Busy", "Switched off", "Wrong number", "Callback requested")
    val visibleTags = if (dir == "missed") listOf("Missed") + tags else tags
    val lostReasons = cfg?.lostReasons?.ifEmpty { null } ?: listOf("Budget", "Location", "Already bought", "Not interested", "Not reachable", "Fake lead")
    val needsLost = f.status == "Lost" && f.lostReason == null

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.after_call_title), style = MaterialTheme.typography.titleLarge)
            Text(call.number, style = MaterialTheme.typography.bodyLarge)

            when (aiState) {
                AiState.Waiting -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.ai_listening), style = MaterialTheme.typography.bodyMedium)
                }
                AiState.NotOnPlan -> Text(stringResource(R.string.ai_pro_only), style = MaterialTheme.typography.bodyMedium)
                AiState.None -> {}
                AiState.Ready -> ai?.let { s ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        AssistChip(onClick = {}, label = { Text(stringResource(R.string.diala_suggested)) }, leadingIcon = { Icon(Icons.Filled.AutoAwesome, null) })
                        s.summary?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
                        s.nextStep?.let { Text(stringResource(R.string.next_step, it), style = MaterialTheme.typography.bodyMedium) }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            s.fieldSuggestions.forEach { (k, v) ->
                                val label = when (k) {
                                    "budget_max", "budget_min" -> Fmt.money((v as? JsonPrimitive)?.doubleOrNull)
                                    "bhk" -> "${(v as? JsonPrimitive)?.contentOrNull} BHK"
                                    else -> (v as? JsonPrimitive)?.contentOrNull ?: v.toString()
                                }
                                val taken = k in f.accepted
                                FilterChip(selected = taken, onClick = { if (!taken) vm.accept(k, v) },
                                    label = { Text(if (taken) "✓ $label" else stringResource(R.string.accept_value, label)) })
                            }
                        }
                    }
                }
            }

            Text(stringResource(R.string.result), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                visibleTags.forEach { t -> FilterChip(f.resultTag == t, { vm.edit("resultTag") { it.copy(resultTag = t) } }, label = { Text(t) }) }
            }
            Text(stringResource(R.string.f_temperature), style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("hot" to R.string.temp_hot, "warm" to R.string.temp_warm, "cold" to R.string.temp_cold).forEach { (k, l) ->
                    FilterChip(f.temperature == k, { vm.edit("temperature") { it.copy(temperature = k) } }, label = { Text(stringResource(l)) })
                }
            }
            var statusOpen by remember { mutableStateOf(false) }
            androidx.compose.foundation.layout.Box {
                OutlinedButton({ statusOpen = true }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(f.status ?: stringResource(R.string.lead_status)) }
                DropdownMenu(statusOpen, { statusOpen = false }) {
                    cfg?.leadStatuses?.forEach { s -> DropdownMenuItem({ Text(s.name) }, { vm.edit("status") { it.copy(status = s.name) }; statusOpen = false }) }
                }
            }
            if (f.status == "Lost") {
                Text(stringResource(R.string.lost_reason_required), style = MaterialTheme.typography.titleMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    lostReasons.forEach { r -> FilterChip(f.lostReason == r, { vm.edit("lostReason") { it.copy(lostReason = r) } }, label = { Text(r) }) }
                }
            }
            DateTimeField(stringResource(R.string.next_followup_pick), f.followupAt, { v -> vm.edit("followupAt") { it.copy(followupAt = v) } })
            if (f.followupAt != null) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("call" to R.string.ft_call, "site_visit" to R.string.ft_visit).forEach { (k, l) ->
                    FilterChip(f.followupType == k, { vm.edit("followupType") { it.copy(followupType = k) } }, label = { Text(stringResource(l)) })
                }
            }
            OutlinedTextField(f.note, { v -> vm.edit("note") { it.copy(note = v) } }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.note)) }, minLines = 2)
            Button({
                vm.save { r ->
                    scope.launch {
                        when (r) {
                            is SubmitResult.Sent -> { snack.showSnackbar(saved); onDismiss() }
                            SubmitResult.Queued -> { snack.showSnackbar(queued); onDismiss() }
                            is SubmitResult.Rejected -> snack.showSnackbar(r.error.message)
                        }
                    }
                }
            }, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = !saving && f.resultTag != null && !needsLost) { Text(stringResource(R.string.save)) }
            Spacer(Modifier.padding(8.dp))
        }
    }
}
