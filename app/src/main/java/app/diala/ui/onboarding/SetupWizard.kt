package app.diala.ui.onboarding

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.diala.R
import app.diala.data.local.Settings
import app.diala.data.net.DialaApi
import app.diala.data.net.SetupCheckIn
import app.diala.data.net.api
import app.diala.data.repo.ConfigRepo
import app.diala.tracking.Logic
import app.diala.tracking.Oem
import app.diala.tracking.Phone
import app.diala.tracking.TrackingEngine
import app.diala.ui.components.DCard
import app.diala.ui.components.errorText
import app.diala.ui.components.userMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

/** One checklist row: green ✓ / red ✗ with a Fix button and a hint. */
data class Check(val key: String, val ok: Boolean, val required: Boolean = true)

data class SetupState(
    val checks: List<Check> = emptyList(),
    val folder: String? = null,
    val testRunning: Boolean = false,
    val testCallSeen: Boolean = false,
    val testRecordingSeen: Boolean = false,
    val privateDialer: Boolean = false,
    val submitting: Boolean = false,
    val error: String? = null,
    val failed: List<String> = emptyList(),
)

@HiltViewModel
class SetupVm @Inject constructor(
    @ApplicationContext private val ctx: Context,
    private val api: DialaApi,
    private val settings: Settings,
    private val configRepo: ConfigRepo,
    private val engine: TrackingEngine,
) : ViewModel() {
    val state = MutableStateFlow(SetupState())
    private var testJob: Job? = null
    private var testStart = 0L

    fun refresh() = viewModelScope.launch {
        val p = Phone.permissions(ctx)
        val cfg = runCatching { configRepo.current() }.getOrNull()
        val folder = engine.recordingFolders(cfg).firstOrNull()?.absolutePath
        val autostart = settings.get(Settings.K.autostartConfirmed) == true
        val recorder = settings.get(Settings.K.recorderConfirmed) == true
        val battery = Phone.batteryOptimisationOff(ctx)
        val privateDialer = Oem.usesPrivateDialer(ctx)
        // Apply atomically on the latest state so a running test call's result is never overwritten.
        state.update { s -> s.copy(folder = folder, privateDialer = privateDialer, checks = listOf(
            Check("phone", p["call_log"] == true && p["phone_state"] == true && p["phone_numbers"] == true && p["call_phone"] == true),
            Check("notifications", p["notifications"] == true),
            Check("files", p["storage"] == true),
            Check("location_camera", p["location"] == true && p["camera"] == true, required = false),
            Check("battery", battery),
            Check("autostart", autostart),
            Check("recorder", recorder),
            Check("folder", folder != null),
            Check("test_call", s.testCallSeen && s.testRecordingSeen),
            Check("storage_space", Phone.freeStorageMb() > 500),
            Check("auto_time", Phone.autoTime(ctx)),
        )) }
    }

    fun confirm(key: androidx.datastore.preferences.core.Preferences.Key<Boolean>) = viewModelScope.launch { settings.set(key, true); refresh() }

    /** Watches for a new work-SIM call and a new recording file after the telecaller places a test call. */
    fun startTestCall() {
        testJob?.cancel()
        testStart = System.currentTimeMillis()
        state.update { it.copy(testRunning = true, testCallSeen = false, testRecordingSeen = false) }
        testJob = viewModelScope.launch {
            val subId = settings.get(Settings.K.workSubId)
            val ids = settings.get(Settings.K.workAccountIds)?.split("|")?.toSet().orEmpty()
            val slot = settings.get(Settings.K.workSlot)
            val until = testStart + 10 * 60_000
            while (isActive && System.currentTimeMillis() < until) {
                val rows = Phone.readCallLog(ctx, Long.MAX_VALUE, testStart - 5_000)
                val call = rows.any { it.date >= testStart - 5_000 && it.duration >= 3 && Logic.isWorkSim(it.accountId, ids, subId, slot, ids.any { i -> i.length > 12 }) }
                val rec = engine.newestRecording(testStart - 5_000)
                if (rec != null) settings.set(Settings.K.recordingFolder, rec.parent)
                state.update { it.copy(testCallSeen = call, testRecordingSeen = rec != null) }
                if (call && rec != null) break
                delay(3_000)
            }
            state.update { it.copy(testRunning = false) }
            refresh()
        }
    }

    fun submit(onPassed: () -> Unit) = viewModelScope.launch {
        val s = state.value
        state.value = s.copy(submitting = true, error = null)
        val p = Phone.permissions(ctx)
        try {
            val out = api { api.setupCheck(SetupCheckIn(
                permissions = p,
                recorderEnabled = settings.get(Settings.K.recorderConfirmed) == true && s.folder != null && !s.privateDialer,
                batteryOptimisationOff = Phone.batteryOptimisationOff(ctx),
                autostartOk = settings.get(Settings.K.autostartConfirmed),
                workSimDetected = settings.get(Settings.K.workSubId)?.let { id -> Phone.sims(ctx).any { it.subId == id } } == true,
                workSimSubscriptionId = settings.get(Settings.K.workSubId)?.toString(),
                workSimSlot = settings.get(Settings.K.workSlot),
                testRecordingFound = s.testRecordingSeen,
                recordingPath = s.folder,
            )) }
            if (out.passed) {
                settings.set(Settings.K.setupPassed, true)
                if (settings.get(Settings.K.setupPassedAt) == null) settings.set(Settings.K.setupPassedAt, System.currentTimeMillis())
                runCatching { configRepo.refresh() }
                onPassed()
            } else state.value = state.value.copy(failed = out.failedChecks)
        } catch (e: Exception) {
            state.value = state.value.copy(error = e.userMessage())
        } finally { state.value = state.value.copy(submitting = false) }
    }
}

private fun titleFor(key: String) = when (key) {
    "phone" -> R.string.chk_phone
    "notifications" -> R.string.chk_notifications
    "files" -> R.string.chk_files
    "location_camera" -> R.string.chk_location_camera
    "battery" -> R.string.chk_battery
    "autostart" -> R.string.chk_autostart
    "recorder" -> R.string.chk_recorder
    "folder" -> R.string.chk_folder
    "test_call" -> R.string.chk_test_call
    "storage_space" -> R.string.chk_storage
    else -> R.string.chk_time
}

private fun hintFor(key: String) = when (key) {
    "phone" -> R.string.hint_phone
    "notifications" -> R.string.hint_notifications
    "files" -> R.string.hint_files
    "location_camera" -> R.string.hint_location_camera
    "battery" -> R.string.hint_battery
    "autostart" -> R.string.hint_autostart
    "recorder" -> when (Oem.recordingHintKey()) {
        "samsung" -> R.string.hint_rec_samsung
        "xiaomi" -> R.string.hint_rec_xiaomi
        "oppo" -> R.string.hint_rec_oppo
        "vivo" -> R.string.hint_rec_vivo
        else -> R.string.hint_rec_generic
    }
    "folder" -> R.string.hint_folder
    "test_call" -> R.string.hint_test_call
    "storage_space" -> R.string.hint_storage
    else -> R.string.hint_time
}

@Composable
fun SetupWizardScreen(onPassed: () -> Unit, vm: SetupVm = hiltViewModel()) {
    val ctx = LocalContext.current
    val st by vm.state.collectAsState()
    val phonePerms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.refresh() }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) vm.refresh() }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(Unit) { vm.refresh() }

    fun fix(key: String) {
        when (key) {
            "phone" -> phonePerms.launch(arrayOf(Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_PHONE_STATE,
                Manifest.permission.READ_PHONE_NUMBERS, Manifest.permission.CALL_PHONE))
            "notifications" -> if (Build.VERSION.SDK_INT >= 33) phonePerms.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                else Oem.startFirst(ctx, listOf(Oem.appDetails(ctx)))
            "files" -> if (Build.VERSION.SDK_INT < 30 || !Oem.startFirst(ctx, listOf(Oem.allFilesIntent(ctx)))) phonePerms.launch(
                if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_AUDIO) else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE))
            "location_camera" -> phonePerms.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.CAMERA))
            "battery" -> Oem.startFirst(ctx, listOf(Oem.batteryIntent(ctx), Oem.appDetails(ctx)))
            "autostart" -> Oem.startFirst(ctx, Oem.autostartIntents(ctx))
            "recorder" -> Oem.startFirst(ctx, Oem.dialerIntents())
            "folder", "test_call" -> vm.startTestCall()
            "storage_space" -> Oem.startFirst(ctx, listOf(android.content.Intent(android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS)))
            else -> Oem.startFirst(ctx, listOf(Oem.dateTimeIntent()))
        }
    }

    OnboardingPage(stringResource(R.string.setup_title), { Text(stringResource(R.string.setup_text)) }) {
        if (st.privateDialer) DCard { Text(stringResource(R.string.private_dialer), color = MaterialTheme.colorScheme.error) }
        st.checks.forEach { c ->
            DCard {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (c.ok) Icons.Filled.CheckCircle else Icons.Filled.Cancel, null,
                            tint = if (c.ok) MaterialTheme.colorScheme.primary else if (c.required) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(10.dp))
                        Text(stringResource(titleFor(c.key)) + if (!c.required) " " + stringResource(R.string.optional) else "",
                            style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    }
                    if (!c.ok) {
                        Spacer(Modifier.height(6.dp))
                        Text(stringResource(hintFor(c.key)), style = MaterialTheme.typography.bodyMedium)
                        if (c.key == "test_call") {
                            Text(stringResource(R.string.test_call_status,
                                if (st.testCallSeen) "✓" else "…", if (st.testRecordingSeen) "✓" else "…"), style = MaterialTheme.typography.bodyMedium)
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button({ fix(c.key) }, Modifier.heightIn(min = 48.dp), enabled = !(c.key == "test_call" && st.testRunning)) {
                                if (c.key == "test_call" && st.testRunning) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                else Text(stringResource(if (c.key == "test_call") R.string.start_test_call else R.string.fix))
                            }
                            if (c.key == "autostart") TextButton({ vm.confirm(Settings.K.autostartConfirmed) }) { Text(stringResource(R.string.i_did_this)) }
                            if (c.key == "recorder") TextButton({ vm.confirm(Settings.K.recorderConfirmed) }) { Text(stringResource(R.string.recording_is_on)) }
                        }
                    }
                }
            }
        }
        st.failed.takeIf { it.isNotEmpty() }?.let {
            Text(stringResource(R.string.setup_failed, it.joinToString(", ")), color = MaterialTheme.colorScheme.error)
        }
        st.error?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error) }
        Spacer(Modifier.height(16.dp))
        val ready = st.checks.filter { it.required && it.key != "test_call" }.all { it.ok }
        Button({ vm.submit(onPassed) }, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = ready && !st.submitting) {
            Text(stringResource(R.string.finish_setup))
        }
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.setup_test_note), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton({ vm.refresh() }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.recheck)) }
    }
}
