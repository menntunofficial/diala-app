package app.diala.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.diala.BuildConfig
import app.diala.data.local.AppDb
import app.diala.data.local.SecureStore
import app.diala.data.local.Settings
import app.diala.data.net.ApiException
import app.diala.data.net.DeviceInfo
import app.diala.data.net.DeviceRegisterIn
import app.diala.data.net.DialaApi
import app.diala.data.net.LogoutIn
import app.diala.data.net.SessionEvent
import app.diala.data.net.SessionEvents
import app.diala.data.net.VersionCheck
import app.diala.data.net.api
import app.diala.data.repo.ConfigRepo
import app.diala.tracking.TrackingEngine
import app.diala.tracking.TrackingService
import app.diala.tracking.Work
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

/** Where the telecaller must be (first-run flow, section 6.1). */
sealed interface Gate {
    data object Loading : Gate
    data class Update(val info: VersionCheck, val blocking: Boolean) : Gate
    data object Language : Gate
    data object Intro : Gate
    data class Login(val message: String? = null) : Gate
    data object ChangePassword : Gate
    data object Consent : Gate
    data object DeviceWait : Gate
    data object WorkSim : Gate
    data object Setup : Gate
    data object Main : Gate
}

@HiltViewModel
class SessionViewModel @Inject constructor(
    @ApplicationContext private val ctx: Context,
    private val api: DialaApi,
    private val store: SecureStore,
    private val settings: Settings,
    private val configRepo: ConfigRepo,
    private val db: AppDb,
    private val engine: TrackingEngine,
    events: SessionEvents,
) : ViewModel() {
    private val _gate = MutableStateFlow<Gate>(Gate.Loading)
    val gate: StateFlow<Gate> = _gate
    private val _update = MutableStateFlow<VersionCheck?>(null)
    /** A newer, optional APK (shown as an Update card). */
    val optionalUpdate: StateFlow<VersionCheck?> = _update
    private var job: Job? = null

    init {
        evaluate()
        viewModelScope.launch {
            events.events.collect { e ->
                when (e) {
                    SessionEvent.LoggedOut -> { localLogout(); _gate.value = Gate.Login(ctx.getString(app.diala.R.string.session_ended)) }
                    SessionEvent.PasswordChangeRequired -> _gate.value = Gate.ChangePassword
                    SessionEvent.ConsentRequired -> _gate.value = Gate.Consent
                    SessionEvent.SetupRequired -> { settings.set(Settings.K.setupPassed, false); _gate.value = Gate.Setup }
                    SessionEvent.DeviceNotApproved -> _gate.value = Gate.DeviceWait
                    SessionEvent.DeviceRevoked -> { localLogout(); _gate.value = Gate.Login(ctx.getString(app.diala.R.string.device_revoked)) }
                    SessionEvent.UpdateRequired -> evaluate(forceVersionCheck = true)
                }
            }
        }
    }

    fun evaluate(forceVersionCheck: Boolean = false) {
        job?.cancel()
        job = viewModelScope.launch { _gate.value = decide(forceVersionCheck) }
    }

    private suspend fun decide(forceVersionCheck: Boolean): Gate {
        // 1. version gate (no auth)
        val last = settings.get(Settings.K.lastVersionCheck) ?: 0
        if (forceVersionCheck || System.currentTimeMillis() - last > 6 * 3600_000 || _gate.value == Gate.Loading) {
            runCatching { api { api.versionCheck() } }.getOrNull()?.let { v ->
                settings.set(Settings.K.lastVersionCheck, System.currentTimeMillis())
                val newer = (v.latestVersionCode ?: 0) > BuildConfig.VERSION_CODE
                if (BuildConfig.VERSION_CODE < v.minVersion || (newer && v.forceUpdate)) return Gate.Update(v, blocking = true)
                _update.value = if (newer) v else null
            }
        }
        // 2. onboarding before login
        if (settings.get(Settings.K.languageChosen) != true) return Gate.Language
        if (settings.get(Settings.K.introShown) != true) return Gate.Intro
        if (!store.loggedIn) return Gate.Login()
        // 3. server checks (fall back to local state when offline)
        try {
            val me = api { api.me() }
            if (me.user.role != "telecaller") {
                logout(); return Gate.Login(ctx.getString(app.diala.R.string.use_dashboard))
            }
            store.userName = me.user.name
            if (me.user.mustChangePassword) return Gate.ChangePassword
            val cfg = configRepo.refresh()
            if (!cfg.consent.accepted) return Gate.Consent
            val dev = api { api.registerDevice(DeviceRegisterIn(DeviceInfo.model, DeviceInfo.manufacturer, DeviceInfo.androidVersion, BuildConfig.VERSION_CODE)) }
            if (dev.status != "active") return Gate.DeviceWait
            if (settings.get(Settings.K.workSubId) == null) return Gate.WorkSim
            if (!cfg.setupPassed) return Gate.Setup
        } catch (e: ApiException) {
            return when (e.code) {
                "password_change_required" -> Gate.ChangePassword
                "consent_required" -> Gate.Consent
                "device_change_pending", "device_mismatch" -> Gate.DeviceWait
                "setup_required" -> Gate.Setup
                "app_update_required" -> { runCatching { api { api.versionCheck() } }.getOrNull()?.let { Gate.Update(it, true) } ?: Gate.Login(e.message) }
                "app_login_not_allowed" -> { logout(); Gate.Login(ctx.getString(app.diala.R.string.use_dashboard)) }
                else -> if (e.status == 401) Gate.Login(ctx.getString(app.diala.R.string.session_ended)) else offlineGate()
            }
        } catch (e: IOException) {
            return offlineGate()
        }
        startTracking()
        return Gate.Main
    }

    /** No network: let a set-up phone keep working from its cache and queues. */
    private suspend fun offlineGate(): Gate =
        if (settings.get(Settings.K.setupPassed) == true && settings.get(Settings.K.workSubId) != null) { startTracking(); Gate.Main }
        else Gate.Login(ctx.getString(app.diala.R.string.err_offline))

    private suspend fun startTracking() {
        Work.schedule(ctx)
        Work.now(ctx, heartbeat = true)
        TrackingService.ensure(ctx, engine, configRepo)
    }

    fun next() = evaluate()
    fun showDeviceWait() { _gate.value = Gate.DeviceWait }
    fun showUpdate(v: VersionCheck) { _gate.value = Gate.Update(v, blocking = false) }

    fun logout() = viewModelScope.launch {
        store.refreshToken?.let { r -> runCatching { api { api.logout(LogoutIn(r)) } } }
        localLogout()
        _gate.value = Gate.Login()
    }

    /** Clears tokens and personal data; keeps unsent call/recording queues for the same user's next login. */
    private suspend fun localLogout() {
        store.clearTokens()
        settings.clearUserState()
        db.cache().clear()
        configRepo.clear()
        TrackingService.stop(ctx)
    }
}
