package app.diala.data.net

import android.content.Context
import android.os.Build
import app.diala.BuildConfig
import app.diala.data.local.SecureStore
import app.diala.data.local.TokenStore
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.serialization.json.Json
import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.Route
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.io.IOException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

val DialaJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
    coerceInputValues = true
    isLenient = true
}

/** Server error with the envelope's code (branch on it) and message (show it). */
class ApiException(
    val status: Int,
    val code: String,
    override val message: String,
    val retryAfterSeconds: Int? = null,
    val requestId: String? = null,
) : IOException("$status $code: $message")

/** Screen-level routing for error codes that change where the user must be (section 4 of the build prompt). */
sealed interface SessionEvent {
    data object LoggedOut : SessionEvent
    data object PasswordChangeRequired : SessionEvent
    data object ConsentRequired : SessionEvent
    data object SetupRequired : SessionEvent
    data object DeviceNotApproved : SessionEvent
    data object DeviceRevoked : SessionEvent
    data object UpdateRequired : SessionEvent
}

@Singleton
class SessionEvents @Inject constructor() {
    private val _events = MutableSharedFlow<SessionEvent>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val events: SharedFlow<SessionEvent> = _events
    @Volatile var last: SessionEvent? = null
        private set
    fun emit(e: SessionEvent) { last = e; _events.tryEmit(e) }
}

/** Maps an error code to the screen it must route to; null = handle on the screen. Unit-tested. */
fun routeFor(status: Int, code: String): SessionEvent? = when {
    status == 426 || code == "app_update_required" -> SessionEvent.UpdateRequired
    code == "password_change_required" -> SessionEvent.PasswordChangeRequired
    code == "consent_required" -> SessionEvent.ConsentRequired
    code == "setup_required" || code == "work_sim_not_configured" -> SessionEvent.SetupRequired
    code == "device_change_pending" || code == "device_mismatch" -> SessionEvent.DeviceNotApproved
    code == "device_revoked" -> SessionEvent.DeviceRevoked
    code in setOf("refresh_token_reused", "refresh_token_invalid", "account_inactive", "tenant_closed") -> SessionEvent.LoggedOut
    else -> null
}

fun parseError(status: Int, body: String?, retryAfter: String? = null, requestId: String? = null): ApiException {
    val env = runCatching { DialaJson.decodeFromString(ErrorEnvelope.serializer(), body ?: "") }.getOrNull()?.error
    return ApiException(status, env?.code?.ifBlank { null } ?: "http_$status", env?.message?.ifBlank { null } ?: "Request failed ($status)",
        retryAfter?.toIntOrNull(), requestId)
}

/** Converts Retrofit's HttpException into ApiException. */
fun Throwable.asApi(): Throwable = if (this is HttpException) {
    val r = response()
    parseError(code(), r?.errorBody()?.string(), r?.headers()?.get("Retry-After"), r?.headers()?.get("X-Request-Id"))
} else this

suspend fun <T> api(block: suspend () -> T): T = try { block() } catch (t: Throwable) { throw t.asApi() }

private val NO_AUTH = listOf("auth/login", "auth/refresh", "auth/app/version-check")

class HeadersInterceptor(private val store: TokenStore, private val appVersion: Int = BuildConfig.VERSION_CODE) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val b = req.newBuilder()
            .header("X-Device-Id", store.deviceId)
            .header("X-App-Version", appVersion.toString())
            .header("Accept-Language", if (Locale.getDefault().language == "hi") "hi" else "en")
            .header("X-Request-Id", UUID.randomUUID().toString())
        val path = req.url.encodedPath
        if (NO_AUTH.none { path.endsWith(it) }) store.accessToken?.let { b.header("Authorization", "Bearer $it") }
        return chain.proceed(b.build())
    }
}

/** Emits routing events for the global error codes, without consuming the body. */
class RoutingInterceptor(private val events: SessionEvents) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val res = chain.proceed(chain.request())
        if (res.code == 403 || res.code == 426) {
            val body = runCatching { res.peekBody(16_384).string() }.getOrNull()
            val code = parseError(res.code, body).code
            routeFor(res.code, code)?.let(events::emit)
        }
        return res
    }
}

/** Single-flight token refresh on 401; logs out when refresh fails. */
class TokenAuthenticator(
    private val store: TokenStore,
    private val events: SessionEvents,
    private val baseUrl: String,
    private val plain: OkHttpClient,
) : Authenticator {
    private val lock = Any()

    override fun authenticate(route: Route?, response: Response): Request? {
        val path = response.request.url.encodedPath
        if (NO_AUTH.any { path.endsWith(it) }) return null
        if (responseCount(response) >= 2) return null
        val used = response.request.header("Authorization")?.removePrefix("Bearer ")
        synchronized(lock) {
            val current = store.accessToken
            if (current != null && current != used) return response.request.withToken(current)
            val refresh = store.refreshToken ?: run { events.emit(SessionEvent.LoggedOut); return null }
            val body = DialaJson.encodeToString(RefreshIn.serializer(), RefreshIn(refresh))
                .toRequestBody("application/json".toMediaType())
            val req = Request.Builder().url("$baseUrl/api/v1/auth/refresh").post(body)
                .header("X-Device-Id", store.deviceId).build()
            return try {
                plain.newCall(req).execute().use { r ->
                    val text = r.body?.string()
                    if (r.isSuccessful && text != null) {
                        val t = DialaJson.decodeFromString(TokensOut.serializer(), text)
                        store.saveTokens(t.accessToken, t.refreshToken)
                        response.request.withToken(t.accessToken)
                    } else {
                        if (r.code in 400..499) { store.clearTokens(); events.emit(SessionEvent.LoggedOut) }
                        null
                    }
                }
            } catch (e: IOException) {
                null // offline: keep tokens, the queue retries later
            }
        }
    }

    private fun Request.withToken(t: String) = newBuilder().header("Authorization", "Bearer $t").build()
    private fun responseCount(r: Response): Int { var n = 1; var p = r.priorResponse; while (p != null) { n++; p = p.priorResponse }; return n }
}

@Module
@InstallIn(SingletonComponent::class)
object NetModule {
    @Provides @Singleton @Named("baseUrl")
    fun baseUrl(@ApplicationContext ctx: Context): String =
        if (BuildConfig.BASE_URL == "mock") MockBackend.start(ctx) else BuildConfig.BASE_URL.trimEnd('/')

    /** For S3 pre-signed URLs and the refresh call: no Diala headers ever go to storage. */
    @Provides @Singleton @Named("plain")
    fun plain(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(120, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true).build()

    @Provides @Singleton
    fun client(store: SecureStore, events: SessionEvents, @Named("baseUrl") base: String, @Named("plain") plain: OkHttpClient): OkHttpClient =
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).writeTimeout(30, TimeUnit.SECONDS)
            .addInterceptor(HeadersInterceptor(store))
            .addInterceptor(RoutingInterceptor(events))
            .authenticator(TokenAuthenticator(store, events, base, plain))
            .build()

    @Provides @Singleton
    fun retrofit(client: OkHttpClient, @Named("baseUrl") base: String): Retrofit = Retrofit.Builder()
        .baseUrl("$base/api/v1/")
        .client(client)
        .addConverterFactory(DialaJson.asConverterFactory("application/json".toMediaType()))
        .build()

    @Provides @Singleton
    fun api(r: Retrofit): DialaApi = r.create(DialaApi::class.java)
}

object DeviceInfo {
    val model: String get() = Build.MODEL ?: "unknown"
    val manufacturer: String get() = Build.MANUFACTURER ?: "unknown"
    val androidVersion: String get() = Build.VERSION.RELEASE ?: Build.VERSION.SDK_INT.toString()
}
