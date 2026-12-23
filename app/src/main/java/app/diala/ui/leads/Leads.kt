package app.diala.ui.leads

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.viewModelScope
import app.diala.R
import app.diala.data.net.DialaApi
import app.diala.data.net.Lead
import app.diala.data.net.Page
import app.diala.data.repo.Cache
import app.diala.data.repo.ConfigRepo
import app.diala.ui.components.DCard
import app.diala.ui.components.EmptyState
import app.diala.ui.components.Fmt
import app.diala.ui.components.ListScreen
import app.diala.ui.components.StateBox
import app.diala.ui.components.StatusChip
import app.diala.ui.components.TempChip
import app.diala.ui.components.bottomSpace
import app.diala.ui.main.LoadVm
import app.diala.ui.main.Nav
import app.diala.ui.main.Routes
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject

data class LeadFilter(val q: String = "", val status: String? = null, val temperature: String? = null, val projectId: String? = null,
                      val untouchedDays: Int? = null, val sort: String = "next_followup_at")

@HiltViewModel
class LeadsVm @Inject constructor(cache: Cache, private val api: DialaApi, val configRepo: ConfigRepo) :
    LoadVm<Page<Lead>>(cache, Page.serializer(Lead.serializer())) {
    val filter = MutableStateFlow(LeadFilter())
    override val cacheKey get() = "leads:" + filter.value.hashCode()
    override suspend fun fetch(): Page<Lead> = filter.value.let {
        api.leads(q = it.q.ifBlank { null }, status = it.status, temperature = it.temperature, projectId = it.projectId,
            untouchedDays = it.untouchedDays, sort = it.sort, size = 100)
    }
    private var debounce: Job? = null
    fun set(f: LeadFilter, typing: Boolean = false) {
        filter.value = f
        debounce?.cancel()
        debounce = viewModelScope.launch { if (typing) delay(350); load() }
    }
}

@Composable
fun LeadsScreen(n: Nav, vm: LeadsVm = hiltViewModel()) {
    val st by vm.state.collectAsState()
    val f by vm.filter.collectAsState()
    val cfg by vm.configRepo.config.collectAsState()
    LaunchedEffect(Unit) { vm.load() }
    Box(Modifier.fillMaxSize()) {
        Column {
            OutlinedTextField(f.q, { vm.set(f.copy(q = it), typing = true) }, Modifier.fillMaxWidth().padding(16.dp, 8.dp),
                leadingIcon = { Icon(Icons.Filled.Search, null) }, placeholder = { Text(stringResource(R.string.search_leads)) }, singleLine = true)
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Pick(stringResource(R.string.f_status), f.status, cfg?.leadStatuses?.map { it.name }.orEmpty()) { vm.set(f.copy(status = it)) }
                Pick(stringResource(R.string.f_temperature), f.temperature, listOf("hot", "warm", "cold")) { vm.set(f.copy(temperature = it)) }
                Pick(stringResource(R.string.f_project), cfg?.projects?.firstOrNull { it.id == f.projectId }?.name, cfg?.projects?.map { it.name }.orEmpty()) { name ->
                    vm.set(f.copy(projectId = cfg?.projects?.firstOrNull { it.name == name }?.id))
                }
                Pick(stringResource(R.string.f_untouched), f.untouchedDays?.let { pluralStringResource(R.plurals.days_n, it, it) }, listOf("3", "7", "15", "30")) {
                    vm.set(f.copy(untouchedDays = it?.toIntOrNull()))
                }
                Pick(stringResource(R.string.f_sort), sortLabel(f.sort), listOf("next_followup_at", "-last_contact_at", "-created_at", "name")) {
                    vm.set(f.copy(sort = it ?: "next_followup_at"))
                }
            }
            StateBox(st, onRefresh = { vm.load() }) { page ->
                ListScreen {
                    if (page.items.isEmpty()) item { EmptyState(stringResource(R.string.leads_empty)) }
                    page.items.forEach { l -> item(l.id) { LeadCard(l, n) } }
                    bottomSpace()
                }
            }
        }
        ExtendedFloatingActionButton(onClick = { n.to(Routes.LEAD_NEW) }, icon = { Icon(Icons.Filled.Add, null) },
            text = { Text(stringResource(R.string.add_lead)) }, modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp))
    }
}

@Composable
private fun sortLabel(s: String) = when (s) {
    "-last_contact_at" -> stringResource(R.string.sort_last_contact)
    "-created_at" -> stringResource(R.string.sort_newest)
    "name" -> stringResource(R.string.sort_name)
    else -> stringResource(R.string.sort_next_followup)
}

@Composable
private fun Pick(label: String, value: String?, options: List<String>, onPick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(selected = value != null, onClick = { open = true }, label = { Text(value ?: label) })
        DropdownMenu(open, { open = false }) {
            DropdownMenuItem({ Text(stringResource(R.string.any)) }, { onPick(null); open = false })
            options.forEach { o -> DropdownMenuItem({ Text(o) }, { onPick(o); open = false }) }
        }
    }
}

@Composable
fun LeadCard(l: Lead, n: Nav) {
    val hindi = Locale.getDefault().language == "hi"
    DCard(onClick = { n.to(Routes.lead(l.id)) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(l.name ?: l.phone, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false))
                    if (l.isShared) { Spacer(Modifier.width(6.dp)); Icon(Icons.Filled.Share, stringResource(R.string.shared)) }
                }
                if (l.name != null) Text(l.phone, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.padding(2.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusChip(l.status, if (l.hotFlag) "purple" else l.colour, l.colourReason)
                    TempChip(l.temperature)
                }
                val meta = listOfNotNull(Fmt.budget(l.budgetMin, l.budgetMax), l.bhk?.let { "$it BHK" },
                    Fmt.ago(l.lastContactAt, hindi)?.let { stringResource(R.string.last_contact, it) }).joinToString(" · ")
                if (meta.isNotBlank()) Text(meta, style = MaterialTheme.typography.bodyMedium)
                l.lastSummary?.let { Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                l.nextStep?.let { Text(stringResource(R.string.next_step, it), style = MaterialTheme.typography.bodyMedium) }
                l.bestTimeToCall?.let { Text(stringResource(R.string.best_time, it), style = MaterialTheme.typography.bodyMedium) }
            }
            FilledTonalIconButton({ n.call(l.phone, l.id) }, Modifier.heightIn(min = 48.dp)) { Icon(Icons.Filled.Call, stringResource(R.string.call)) }
        }
    }
}
