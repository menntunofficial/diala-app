package app.diala.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.SentimentSatisfied
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.diala.R
import app.diala.data.net.ApiException
import app.diala.ui.theme.statusStyle
import java.io.IOException

/** Every screen's state (section 6.4): loading, data (maybe offline), or error. */
sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Ready<T>(val data: T, val offline: Boolean = false, val refreshing: Boolean = false) : UiState<T>
    data class Failed(val message: String, val offline: Boolean) : UiState<Nothing>
}

fun Throwable.userMessage(): String = when (this) {
    is ApiException -> message
    is IOException -> "offline"
    else -> message ?: "error"
}

@Composable
fun errorText(t: String): String = if (t == "offline") stringResource(R.string.err_offline) else
    if (t == "error") stringResource(R.string.err_generic) else t

/** Standard screen body with pull-to-refresh, skeletons, empty/error/offline handling. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun <T> StateBox(
    state: UiState<T>,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit,
) {
    val refreshing = state is UiState.Ready && state.refreshing
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = modifier.fillMaxSize()) {
        when (state) {
            UiState.Loading -> Skeleton()
            is UiState.Failed -> ErrorState(errorText(state.message), state.offline, onRefresh)
            is UiState.Ready -> Column(Modifier.fillMaxSize()) {
                if (state.offline) OfflineBanner()
                Box(Modifier.weight(1f)) { content(state.data) }
            }
        }
    }
}

@Composable
fun OfflineBanner() {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.CloudOff, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.offline_banner), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
fun Skeleton(rows: Int = 6) {
    val t = rememberInfiniteTransition(label = "sk")
    val a by t.animateFloat(0.35f, 0.8f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "a")
    Column(Modifier.fillMaxSize().padding(16.dp).semantics { contentDescription = "Loading" }, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        repeat(rows) {
            Box(Modifier.fillMaxWidth().height(72.dp).clip(RoundedCornerShape(12.dp)).alpha(a)
                .background(MaterialTheme.colorScheme.surfaceVariant))
        }
    }
}

@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Filled.SentimentSatisfied, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(12.dp))
        Text(text, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
fun ErrorState(message: String, offline: Boolean, onRetry: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(Icons.Filled.CloudOff, null, Modifier.size(48.dp))
        Spacer(Modifier.height(12.dp))
        Text(if (offline) stringResource(R.string.err_offline) else message, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        Button(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.retry)) }
    }
}

/** API colour + text + icon; tap shows the colour_reason. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StatusChip(text: String, colour: String?, reason: String? = null, modifier: Modifier = Modifier) {
    val st = statusStyle(colour, isSystemInDarkTheme())
    var show by remember { mutableStateOf(false) }
    Row(modifier.clip(RoundedCornerShape(50)).background(st.bg)
        .combinedClickable(enabled = reason != null, onClick = { show = true }, onLongClick = { show = true })
        .padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(st.icon, null, Modifier.size(14.dp), tint = st.fg)
        Spacer(Modifier.width(4.dp))
        Text(text, color = st.fg, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (show && reason != null) AlertDialog(onDismissRequest = { show = false },
        confirmButton = { TextButton({ show = false }) { Text(stringResource(R.string.ok)) } },
        title = { Text(text) }, text = { Text(reason) })
}

@Composable
fun TempChip(temperature: String?) {
    if (temperature == null) return
    val (label, colour) = when (temperature) {
        "hot" -> stringResource(R.string.temp_hot) to "red"
        "warm" -> stringResource(R.string.temp_warm) to "yellow"
        else -> stringResource(R.string.temp_cold) to "blue"
    }
    StatusChip(label, colour)
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp))
}

@Composable
fun DCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val m = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
    if (onClick != null) Card(onClick = onClick, modifier = m, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(1.dp)) { Box(Modifier.padding(14.dp)) { content() } }
    else Card(modifier = m, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(1.dp)) { Box(Modifier.padding(14.dp)) { content() } }
}

@Composable
fun Ring(value: Float, label: String, sub: String, colour: String?) {
    val st = statusStyle(colour, isSystemInDarkTheme())
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(84.dp)) {
        Box(contentAlignment = Alignment.Center) {
            CircularProgressIndicator(progress = { value.coerceIn(0f, 1f) }, modifier = Modifier.size(64.dp),
                color = st.fg, trackColor = st.bg, strokeWidth = 6.dp)
            Text(label, style = MaterialTheme.typography.labelLarge)
        }
        Spacer(Modifier.height(4.dp))
        Text(sub, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, maxLines = 2)
    }
}

@Composable
fun Dot(colour: String?) {
    val st = statusStyle(colour, isSystemInDarkTheme())
    Box(Modifier.size(10.dp).clip(CircleShape).background(st.fg))
}

fun LazyListScope.bottomSpace() { item { Spacer(Modifier.height(96.dp)) } }

@Composable
fun ListScreen(padding: PaddingValues = PaddingValues(0.dp), content: LazyListScope.() -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = padding, content = content)
}

@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlinedButton(onClick = onClick, modifier = modifier.heightIn(min = 48.dp)) { Text(text) }
}
