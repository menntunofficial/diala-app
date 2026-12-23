package app.diala.data.repo

import app.diala.data.local.AppDb
import app.diala.data.local.CacheEntity
import app.diala.data.local.Settings
import app.diala.data.net.ApiException
import app.diala.data.net.AppConfig
import app.diala.data.net.DialaApi
import app.diala.data.net.DialaJson
import app.diala.data.net.api
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.KSerializer
import javax.inject.Inject
import javax.inject.Singleton

/** A screen's data: fresh from the server, or the last cached copy when offline. */
data class Loaded<T>(val data: T, val offline: Boolean, val savedAt: Long)

@Singleton
class Cache @Inject constructor(private val db: AppDb) {
    suspend fun <T> load(key: String, ser: KSerializer<T>, fetch: suspend () -> T): Loaded<T> = try {
        val v = api { fetch() }
        db.cache().put(CacheEntity(key, DialaJson.encodeToString(ser, v), System.currentTimeMillis()))
        Loaded(v, offline = false, savedAt = System.currentTimeMillis())
    } catch (e: Exception) {
        val c = db.cache().get(key)
        if (c != null && (e !is ApiException || e.status >= 500 || e.status == 429)) {
            Loaded(DialaJson.decodeFromString(ser, c.json), offline = true, savedAt = c.savedAt)
        } else throw e
    }
}

/** The tenant's app config (working hours, work SIM, recording folders, lists for forms). */
@Singleton
class ConfigRepo @Inject constructor(private val api: DialaApi, private val settings: Settings) {
    private val _config = MutableStateFlow<AppConfig?>(null)
    val config: StateFlow<AppConfig?> = _config

    suspend fun current(): AppConfig {
        _config.value?.let { return it }
        val saved = settings.get(Settings.K.configJson)?.let {
            runCatching { DialaJson.decodeFromString(AppConfig.serializer(), it) }.getOrNull()
        }
        if (saved != null) { _config.value = saved; return saved }
        return refresh()
    }

    suspend fun refresh(): AppConfig {
        val c = api { api.config() }
        _config.value = c
        settings.set(Settings.K.configJson, DialaJson.encodeToString(AppConfig.serializer(), c))
        settings.set(Settings.K.consentAccepted, c.consent.accepted)
        settings.set(Settings.K.setupPassed, c.setupPassed)
        return c
    }

    fun clear() { _config.value = null }
}
