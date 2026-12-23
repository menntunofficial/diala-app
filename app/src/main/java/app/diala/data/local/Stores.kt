package app.diala.data.local

import android.content.Context
import android.content.SharedPreferences
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** What the network layer needs from token storage (lets the refresh logic be unit-tested). */
interface TokenStore {
    val deviceId: String
    var accessToken: String?
    val refreshToken: String?
    fun saveTokens(access: String, refresh: String)
    fun clearTokens()
}

/** Tokens and the install's device id, in Android Keystore-backed encrypted prefs. Never logged. */
@Singleton
class SecureStore @Inject constructor(@ApplicationContext ctx: Context) : TokenStore {
    private val prefs: SharedPreferences = run {
        val key = MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            ctx, "diala_secure", key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    @Volatile private var accessCache: String? = null

    override val deviceId: String
        get() = prefs.getString("device_id", null) ?: UUID.randomUUID().toString().replace("-", "").also {
            prefs.edit().putString("device_id", it).apply()
        }

    override var accessToken: String?
        get() = accessCache ?: prefs.getString("access", null).also { accessCache = it }
        set(v) { accessCache = v; prefs.edit().putString("access", v).apply() }

    override var refreshToken: String?
        get() = prefs.getString("refresh", null)
        set(v) { prefs.edit().putString("refresh", v).commit() }

    /** The user these queues belong to (queues are kept across logout for the same user). */
    var userId: String?
        get() = prefs.getString("user_id", null)
        set(v) { prefs.edit().putString("user_id", v).apply() }

    var userName: String?
        get() = prefs.getString("user_name", null)
        set(v) { prefs.edit().putString("user_name", v).apply() }

    override fun saveTokens(access: String, refresh: String) {
        accessCache = access
        prefs.edit().putString("access", access).putString("refresh", refresh).commit()
    }

    override fun clearTokens() {
        accessCache = null
        prefs.edit().remove("access").remove("refresh").commit()
    }

    val loggedIn: Boolean get() = refreshToken != null
}

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore("diala_settings")

/** Non-secret app state: onboarding progress, work SIM, sync cursors, cached config. */
@Singleton
class Settings @Inject constructor(@ApplicationContext private val ctx: Context) {
    private val ds = ctx.dataStore

    object K {
        val languageChosen = booleanPreferencesKey("language_chosen")
        val introShown = booleanPreferencesKey("intro_shown")
        val workSubId = intPreferencesKey("work_sub_id")
        val workSlot = intPreferencesKey("work_slot")
        val workAccountIds = stringPreferencesKey("work_account_ids")
        val workSimLabel = stringPreferencesKey("work_sim_label")
        val setupPassed = booleanPreferencesKey("setup_passed")
        val setupPassedAt = longPreferencesKey("setup_passed_at")
        val consentAccepted = booleanPreferencesKey("consent_accepted")
        val autostartConfirmed = booleanPreferencesKey("autostart_confirmed")
        val recorderConfirmed = booleanPreferencesKey("recorder_confirmed")
        val callCursor = longPreferencesKey("call_cursor")
        val lastCallSync = longPreferencesKey("last_call_sync")
        val lastHeartbeat = longPreferencesKey("last_heartbeat")
        val lastVersionCheck = longPreferencesKey("last_version_check")
        val configJson = stringPreferencesKey("config_json")
        val recordingFolder = stringPreferencesKey("recording_folder")
        val dialerPrivate = booleanPreferencesKey("dialer_private")
        val tamperFlags = stringPreferencesKey("tamper_flags")
        val lastErrors = stringPreferencesKey("last_errors")
        val attendanceDate = stringPreferencesKey("attendance_date")
        val checkinAt = stringPreferencesKey("checkin_at")
        val checkoutAt = stringPreferencesKey("checkout_at")
        val lastDialedLeadId = stringPreferencesKey("last_dialed_lead")
        val lastDialedNumber = stringPreferencesKey("last_dialed_number")
        val lastDialedAt = longPreferencesKey("last_dialed_at")
        val permissionsLost = booleanPreferencesKey("permissions_lost")
        val updateAvailableCode = intPreferencesKey("update_available_code")
    }

    val flow: Flow<Preferences> = ds.data

    suspend fun <T> get(key: Preferences.Key<T>): T? = ds.data.first()[key]
    fun <T> watch(key: Preferences.Key<T>): Flow<T?> = ds.data.map { it[key] }
    suspend fun <T> set(key: Preferences.Key<T>, value: T?) {
        ds.edit { if (value == null) it.remove(key) else it[key] = value }
    }

    /** Personal data cleared on logout; device-bound queues and setup stay. */
    suspend fun clearUserState() {
        ds.edit {
            it.remove(K.consentAccepted); it.remove(K.configJson); it.remove(K.attendanceDate)
            it.remove(K.checkinAt); it.remove(K.checkoutAt); it.remove(K.lastDialedLeadId)
            it.remove(K.lastDialedNumber); it.remove(K.lastDialedAt)
        }
    }

    /** A different user logged in on this phone: forget the previous person's setup too. */
    suspend fun clearForNewUser() {
        clearUserState()
        ds.edit {
            it.remove(K.workSubId); it.remove(K.workSlot); it.remove(K.workAccountIds); it.remove(K.workSimLabel)
            it.remove(K.setupPassed); it.remove(K.setupPassedAt); it.remove(K.callCursor)
        }
    }
}
