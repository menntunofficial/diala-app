package app.diala.ui.onboarding

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.diala.BuildConfig
import app.diala.R
import app.diala.data.local.AppDb
import app.diala.data.local.SecureStore
import app.diala.data.local.Settings
import app.diala.data.net.ApiException
import app.diala.data.net.ConsentIn
import app.diala.data.net.ConsentText
import app.diala.data.net.DeviceInfo
import app.diala.data.net.DialaApi
import app.diala.data.net.LoginIn
import app.diala.data.net.PasswordChangeIn
import app.diala.data.net.api
import app.diala.data.repo.ConfigRepo
import app.diala.tracking.Logic
import app.diala.tracking.Phone
import app.diala.tracking.Sim
import app.diala.ui.components.DCard
import app.diala.ui.components.errorText
import app.diala.ui.components.userMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@Composable
fun OnboardingPage(title: String, body: (@Composable () -> Unit)? = null, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().verticalScroll(rememberScrollState()).padding(24.dp)) {
        Spacer(Modifier.height(24.dp))
        Text(stringResource(R.string.brand_name), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(8.dp))
        Text(title, style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(12.dp))
        body?.invoke()
        Spacer(Modifier.height(20.dp))
        content()
    }
}

// ------------------------------------------------------------ language + intro
@HiltViewModel
class PrefsVm @Inject constructor(val settings: Settings) : ViewModel() {
    fun mark(key: androidx.datastore.preferences.core.Preferences.Key<Boolean>, done: () -> Unit) =
        viewModelScope.launch { settings.set(key, true); done() }
}

fun setLanguage(tag: String) = AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(tag))

@Composable
fun LanguageScreen(onDone: () -> Unit, vm: PrefsVm = hiltViewModel()) {
    OnboardingPage(stringResource(R.string.choose_language), { Text(stringResource(R.string.tagline)) }) {
        Button({ setLanguage("en"); vm.mark(Settings.K.languageChosen, onDone) }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("English") }
        Spacer(Modifier.height(12.dp))
        Button({ setLanguage("hi"); vm.mark(Settings.K.languageChosen, onDone) }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("हिन्दी") }
    }
}

@Composable
fun IntroScreen(onDone: () -> Unit, vm: PrefsVm = hiltViewModel()) {
    OnboardingPage(stringResource(R.string.intro_title), { Text(stringResource(R.string.intro_text), style = MaterialTheme.typography.bodyLarge) }) {
        Text(stringResource(R.string.tagline_hi), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(24.dp))
        Button({ vm.mark(Settings.K.introShown, onDone) }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.get_started)) }
    }
}

// ------------------------------------------------------------ login
@HiltViewModel
class LoginVm @Inject constructor(
    private val api: DialaApi, private val store: SecureStore, private val settings: Settings, private val db: AppDb,
) : ViewModel() {
    val busy = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)

    fun login(email: String, password: String, onOk: () -> Unit, onDeviceWait: () -> Unit) = viewModelScope.launch {
        busy.value = true; error.value = null
        try {
            val t = api { api.login(LoginIn(email.trim(), password, "app", store.deviceId, DeviceInfo.model, DeviceInfo.manufacturer,
                DeviceInfo.androidVersion, BuildConfig.VERSION_CODE)) }
            val uid = t.user?.id
            if (uid != null && store.userId != null && store.userId != uid) {
                // A different person on this phone: the previous user's unsent queues can't be sent as this user.
                db.calls().clear(); db.recordings().clear(); db.outbox().clear(); settings.clearForNewUser()
            }
            store.userId = uid; store.userName = t.user?.name
            store.saveTokens(t.accessToken, t.refreshToken)
            onOk()
        } catch (e: ApiException) {
            when (e.code) {
                "device_change_pending" -> onDeviceWait()
                else -> error.value = e.message
            }
        } catch (e: Exception) { error.value = e.userMessage() } finally { busy.value = false }
    }
}

@Composable
fun LoginScreen(message: String?, onOk: () -> Unit, onDeviceWait: () -> Unit, vm: LoginVm = hiltViewModel()) {
    var email by rememberSaveable { mutableStateOf("") }
    var pw by rememberSaveable { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    val busy by vm.busy.collectAsState()
    val err by vm.error.collectAsState()
    OnboardingPage(stringResource(R.string.login_title)) {
        (err ?: message)?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error); Spacer(Modifier.height(12.dp)) }
        OutlinedTextField(email, { email = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.email)) }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(pw, { pw = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.password)) }, singleLine = true,
            visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            trailingIcon = { IconButton({ show = !show }) { Icon(if (show) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, stringResource(R.string.show_password)) } })
        Spacer(Modifier.height(20.dp))
        Button({ vm.login(email, pw, onOk, onDeviceWait) }, Modifier.fillMaxWidth().heightIn(min = 56.dp),
            enabled = !busy && email.contains("@") && pw.isNotEmpty()) {
            if (busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.login))
        }
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.forgot_password), style = MaterialTheme.typography.bodyMedium)
    }
}

// ------------------------------------------------------------ change password
@HiltViewModel
class PasswordVm @Inject constructor(private val api: DialaApi, private val store: SecureStore) : ViewModel() {
    val busy = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    fun change(current: String, new: String, onOk: () -> Unit) = viewModelScope.launch {
        busy.value = true; error.value = null
        try {
            val t = api { api.changePassword(PasswordChangeIn(current, new)) }
            store.saveTokens(t.accessToken, t.refreshToken); onOk()
        } catch (e: Exception) { error.value = e.userMessage() } finally { busy.value = false }
    }
}

@Composable
fun ChangePasswordScreen(onOk: () -> Unit, vm: PasswordVm = hiltViewModel()) {
    var cur by rememberSaveable { mutableStateOf("") }
    var new by rememberSaveable { mutableStateOf("") }
    var conf by rememberSaveable { mutableStateOf("") }
    val busy by vm.busy.collectAsState()
    val err by vm.error.collectAsState()
    val longEnough = new.length >= 8
    val distinct = new.toSet().size >= 4
    val match = new.isNotEmpty() && new == conf
    OnboardingPage(stringResource(R.string.set_password), { Text(stringResource(R.string.set_password_text)) }) {
        err?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error); Spacer(Modifier.height(12.dp)) }
        listOf(Triple(cur, R.string.current_password) { v: String -> cur = v }, Triple(new, R.string.new_password) { v: String -> new = v },
            Triple(conf, R.string.confirm_password) { v: String -> conf = v }).forEach { (v, l, set) ->
            OutlinedTextField(v, set, Modifier.fillMaxWidth(), label = { Text(stringResource(l)) }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            Spacer(Modifier.height(10.dp))
        }
        Rule(longEnough, stringResource(R.string.pw_rule_length))
        Rule(distinct, stringResource(R.string.pw_rule_distinct))
        Rule(match, stringResource(R.string.pw_rule_match))
        Spacer(Modifier.height(16.dp))
        Button({ vm.change(cur, new, onOk) }, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = !busy && cur.isNotEmpty() && longEnough && distinct && match) {
            Text(stringResource(R.string.save_password))
        }
    }
}

@Composable
private fun Rule(ok: Boolean, text: String) {
    Text((if (ok) "✓ " else "• ") + text, color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium)
}

// ------------------------------------------------------------ consent
@HiltViewModel
class ConsentVm @Inject constructor(private val api: DialaApi, private val settings: Settings) : ViewModel() {
    val text = MutableStateFlow<ConsentText?>(null)
    val error = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)
    init { load() }
    fun load() = viewModelScope.launch {
        error.value = null
        try { text.value = api { api.consent() } } catch (e: Exception) { error.value = e.userMessage() }
    }
    fun accept(onOk: () -> Unit) = viewModelScope.launch {
        val v = text.value ?: return@launch
        busy.value = true
        try { api { api.acceptConsent(ConsentIn(v.version)) }; settings.set(Settings.K.consentAccepted, true); onOk() }
        catch (e: Exception) { error.value = e.userMessage() } finally { busy.value = false }
    }
}

@Composable
fun ConsentScreen(onAccepted: () -> Unit, onDecline: () -> Unit, vm: ConsentVm = hiltViewModel()) {
    val t by vm.text.collectAsState()
    val err by vm.error.collectAsState()
    val busy by vm.busy.collectAsState()
    OnboardingPage(stringResource(R.string.consent_title), { Text(stringResource(R.string.consent_intro)) }) {
        err?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error); OutlinedButton(vm::load) { Text(stringResource(R.string.retry)) } }
        val c = t
        if (c != null) {
            DCard { Text(c.text, style = MaterialTheme.typography.bodyLarge) }
            Text(stringResource(R.string.consent_version, c.version), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
            Button({ vm.accept(onAccepted) }, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = !busy) { Text(stringResource(R.string.accept)) }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onDecline, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.decline)) }
        } else if (err == null) CircularProgressIndicator()
    }
}

// ------------------------------------------------------------ device approval
@Composable
fun DeviceWaitScreen(onRefresh: () -> Unit, onLogout: () -> Unit) {
    OnboardingPage(stringResource(R.string.device_wait_title), { Text(stringResource(R.string.device_wait_text)) }) {
        Icon(Icons.Filled.PhoneAndroid, null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(24.dp))
        Button(onRefresh, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.check_again)) }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onLogout, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.logout)) }
    }
}

// ------------------------------------------------------------ work SIM
@HiltViewModel
class WorkSimVm @Inject constructor(@ApplicationContext private val ctx: Context, private val settings: Settings,
                                    private val configRepo: ConfigRepo) : ViewModel() {
    val sims = MutableStateFlow<List<Sim>>(emptyList())
    val adminNumber = MutableStateFlow<String?>(null)
    fun load() = viewModelScope.launch {
        sims.value = Phone.sims(ctx)
        adminNumber.value = runCatching { configRepo.current().workSim.number }.getOrNull()
    }
    fun preselect(list: List<Sim>, admin: String?): Sim? = list.firstOrNull { Logic.sameNumber(it.number, admin) } ?: list.singleOrNull()
    fun choose(s: Sim, onOk: () -> Unit) = viewModelScope.launch {
        settings.set(Settings.K.workSubId, s.subId)
        settings.set(Settings.K.workSlot, s.slot)
        settings.set(Settings.K.workAccountIds, s.accountIds.joinToString("|"))
        settings.set(Settings.K.workSimLabel, "${s.carrier} · SIM ${s.slot + 1}")
        onOk()
    }
}

@Composable
fun WorkSimScreen(onDone: () -> Unit, vm: WorkSimVm = hiltViewModel()) {
    val sims by vm.sims.collectAsState()
    val admin by vm.adminNumber.collectAsState()
    var picked by remember { mutableStateOf<Int?>(null) }
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.load() }
    val ask = { perms.launch(arrayOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_PHONE_NUMBERS)) }
    LaunchedEffect(Unit) { ask() }
    LaunchedEffect(sims, admin) { if (picked == null) picked = vm.preselect(sims, admin)?.subId }
    OnboardingPage(stringResource(R.string.work_sim_title), { Text(stringResource(R.string.work_sim_text, admin ?: "—")) }) {
        if (sims.isEmpty()) {
            Text(stringResource(R.string.work_sim_none))
            Spacer(Modifier.height(12.dp))
            OutlinedButton({ ask() }) { Text(stringResource(R.string.retry)) }
        }
        sims.forEach { s ->
            DCard(onClick = { picked = s.subId }) {
                Row(Modifier.fillMaxWidth().selectable(picked == s.subId, onClick = { picked = s.subId }), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(picked == s.subId, { picked = s.subId })
                    Icon(Icons.Filled.SimCard, null)
                    Spacer(Modifier.size(8.dp))
                    Column {
                        Text("SIM ${s.slot + 1} · ${s.carrier}", style = MaterialTheme.typography.titleMedium)
                        Text(s.number ?: stringResource(R.string.number_hidden), style = MaterialTheme.typography.bodyMedium)
                        if (Logic.sameNumber(s.number, admin)) Text(stringResource(R.string.matches_admin), color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.work_sim_note), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Start)
        Spacer(Modifier.height(16.dp))
        Button({ sims.firstOrNull { it.subId == picked }?.let { vm.choose(it, onDone) } }, Modifier.fillMaxWidth().heightIn(min = 56.dp),
            enabled = picked != null) { Text(stringResource(R.string.confirm_work_sim)) }
    }
}
