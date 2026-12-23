package app.diala.ui.inbox

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.viewModelScope
import app.diala.R
import app.diala.data.net.DialaApi
import app.diala.data.net.InboxItem
import app.diala.data.net.Page
import app.diala.data.net.api
import app.diala.data.repo.Cache
import app.diala.ui.components.DCard
import app.diala.ui.components.Dot
import app.diala.ui.components.EmptyState
import app.diala.ui.components.Fmt
import app.diala.ui.components.ListScreen
import app.diala.ui.components.StateBox
import app.diala.ui.components.bottomSpace
import app.diala.ui.main.LoadVm
import app.diala.ui.main.Nav
import app.diala.ui.main.Routes
import app.diala.ui.me.SubPage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class InboxVm @Inject constructor(cache: Cache, private val api: DialaApi) : LoadVm<Page<InboxItem>>(cache, Page.serializer(InboxItem.serializer())) {
    override val cacheKey = "inbox"
    override suspend fun fetch() = api.inbox(1, 100)
    fun read(ids: List<String>, done: () -> Unit) = viewModelScope.launch { runCatching { api { api.inboxRead(ids) } }; load(); done() }
    fun readAll(done: () -> Unit) = viewModelScope.launch { runCatching { api { api.inboxReadAll() } }; load(); done() }
}

@Composable
fun InboxScreen(n: Nav, onOpened: () -> Unit, vm: InboxVm = hiltViewModel()) {
    val st by vm.state.collectAsState()
    val hindi = Locale.getDefault().language == "hi"
    LaunchedEffect(Unit) { vm.load() }
    SubPage(stringResource(R.string.inbox), n) {
        StateBox(st, onRefresh = { vm.load() }) { page ->
            ListScreen {
                if ((page.unread ?: 0) > 0) item { TextButton({ vm.readAll(onOpened) }, Modifier) { Text(stringResource(R.string.mark_all_read)) } }
                if (page.items.isEmpty()) item { EmptyState(stringResource(R.string.inbox_empty)) }
                page.items.forEach { i -> item(i.id) {
                    val leadId = (i.payload["lead_id"] as? JsonPrimitive)?.contentOrNull
                    DCard(onClick = {
                        if (i.readAt == null) vm.read(listOf(i.id), onOpened)
                        when {
                            leadId != null -> n.to(Routes.lead(leadId))
                            i.type.contains("target") || i.type.contains("nudge") -> n.to(Routes.PERF)
                            i.type.contains("badge") -> n.to(Routes.BOARD)
                        }
                    }) {
                        Row(verticalAlignment = Alignment.Top) {
                            if (i.readAt == null) { Dot("blue"); Spacer(Modifier.width(8.dp)) }
                            Column {
                                Text(i.title, style = MaterialTheme.typography.titleMedium,
                                    fontWeight = if (i.readAt == null) FontWeight.Bold else FontWeight.Normal)
                                (i.payload["body"] as? JsonPrimitive)?.contentOrNull?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                                Text(Fmt.ago(i.createdAt, hindi) ?: "", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                } }
                bottomSpace()
            }
        }
    }
}
