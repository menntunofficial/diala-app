package app.diala.ui.leads

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.diala.R
import app.diala.data.net.LeadCreateIn
import app.diala.data.repo.Actions
import app.diala.data.repo.ConfigRepo
import app.diala.data.repo.SubmitResult
import app.diala.tracking.Logic
import app.diala.ui.main.Nav
import app.diala.ui.main.Routes
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import javax.inject.Inject

@HiltViewModel
class AddLeadVm @Inject constructor(private val actions: Actions, val configRepo: ConfigRepo) : ViewModel() {
    val busy = MutableStateFlow(false)
    fun save(body: LeadCreateIn, done: (SubmitResult) -> Unit) = viewModelScope.launch {
        busy.value = true
        try { done(actions.createLead(body)) } finally { busy.value = false }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddLeadScreen(n: Nav, snack: SnackbarHostState, vm: AddLeadVm = hiltViewModel()) {
    val cfg by vm.configRepo.config.collectAsState()
    val busy by vm.busy.collectAsState()
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf("") }
    var phone by rememberSaveable { mutableStateOf("") }
    var projectId by rememberSaveable { mutableStateOf<String?>(null) }
    var source by rememberSaveable { mutableStateOf("") }
    var budget by rememberSaveable { mutableStateOf("") }
    var bhk by rememberSaveable { mutableStateOf("") }
    var purpose by rememberSaveable { mutableStateOf("") }
    var loc by rememberSaveable { mutableStateOf("") }
    var projOpen by remember { mutableStateOf(false) }
    val normalized = Logic.normalizeNumber(phone)
    val valid = normalized != null && normalized.filter { it.isDigit() }.length >= 10
    val queuedMsg = stringResource(R.string.saved_offline)
    val mergedMsg = stringResource(R.string.lead_merged)

    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.add_lead)) },
        navigationIcon = { IconButton({ n.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } }) }) { pad ->
        Column(Modifier.padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(phone, { phone = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.phone)) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                supportingText = { normalized?.let { Text(it) } })
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.name)) }, singleLine = true)
            Box {
                OutlinedButton({ projOpen = true }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                    Text(cfg?.projects?.firstOrNull { it.id == projectId }?.name ?: stringResource(R.string.choose_project))
                }
                DropdownMenu(projOpen, { projOpen = false }) {
                    DropdownMenuItem({ Text(stringResource(R.string.none)) }, { projectId = null; projOpen = false })
                    cfg?.projects?.forEach { p -> DropdownMenuItem({ Text(p.name + (p.location?.let { " · $it" } ?: "")) }, { projectId = p.id; projOpen = false }) }
                }
            }
            OutlinedTextField(source, { source = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.source)) }, singleLine = true)
            OutlinedTextField(budget, { budget = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.budget_lakh)) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            OutlinedTextField(bhk, { bhk = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.bhk)) }, singleLine = true)
            OutlinedTextField(purpose, { purpose = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.purpose)) }, singleLine = true)
            OutlinedTextField(loc, { loc = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.location_pref)) }, singleLine = true)
            Button({
                vm.save(LeadCreateIn(name.trim().ifBlank { null }, normalized!!, source.trim().ifBlank { null }, projectId, null,
                    budget.toDoubleOrNull()?.times(100_000), bhk.trim().ifBlank { null }, purpose.trim().ifBlank { null }, loc.trim().ifBlank { null })) { r ->
                    scope.launch {
                        when (r) {
                            is SubmitResult.Sent -> {
                                val o = r.body as? JsonObject
                                val id = (o?.get("id") as? JsonPrimitive)?.contentOrNull
                                if ((o?.get("merged_into_existing") as? JsonPrimitive)?.booleanOrNull == true) snack.showSnackbar(mergedMsg)
                                n.back(); if (id != null) n.to(Routes.lead(id))
                            }
                            SubmitResult.Queued -> { snack.showSnackbar(queuedMsg); n.back() }
                            is SubmitResult.Rejected -> snack.showSnackbar(r.error.message)
                        }
                    }
                }
            }, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = valid && !busy) { Text(stringResource(R.string.save_lead)) }
            Text(stringResource(R.string.add_lead_note), style = MaterialTheme.typography.bodyMedium)
        }
    }
}
