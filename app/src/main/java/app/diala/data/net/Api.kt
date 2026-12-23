package app.diala.data.net

import kotlinx.serialization.json.JsonObject
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

/** Every endpoint the telecaller app uses. Base: {BASE_URL}/api/v1/ (see docs/FRONTEND_ANDROID_APP_API.md). */
interface DialaApi {
    // ---- auth (login/refresh have no access token; see AuthInterceptor)
    @POST("auth/login") suspend fun login(@Body body: LoginIn): TokensOut
    @POST("auth/refresh") suspend fun refresh(@Body body: RefreshIn): TokensOut
    @POST("auth/logout") suspend fun logout(@Body body: LogoutIn): Response<ResponseBody>
    @POST("auth/password/change") suspend fun changePassword(@Body body: PasswordChangeIn): TokensOut
    @GET("auth/me") suspend fun me(): MeOut
    @POST("auth/device/register") suspend fun registerDevice(@Body body: DeviceRegisterIn): DeviceOut
    @GET("auth/app/version-check") suspend fun versionCheck(): VersionCheck

    // ---- setup / health
    @GET("app/config") suspend fun config(): AppConfig
    @GET("app/consent") suspend fun consent(): ConsentText
    @POST("app/consent") suspend fun acceptConsent(@Body body: ConsentIn): JsonObject
    @POST("app/setup-check") suspend fun setupCheck(@Body body: SetupCheckIn): SetupCheckOut
    @POST("app/heartbeat") suspend fun heartbeat(@Body body: HeartbeatIn): HeartbeatOut
    @GET("app/tracking-info") suspend fun trackingInfo(): TrackingInfo
    @GET("app/health-checklist") suspend fun healthChecklist(): HealthChecklist

    // ---- calls and recordings
    @POST("app/calls/sync") suspend fun syncCalls(@Body body: SyncIn): SyncOut
    @POST("app/recordings/upload-url") suspend fun recordingUploadUrl(@Body body: UploadUrlIn): PresignedPut
    @POST("app/recordings/complete") suspend fun recordingComplete(@Body body: RecordingCompleteIn): RecordingCompleteOut
    @POST("app/recordings/unmatched") suspend fun recordingUnmatched(@Header("Idempotency-Key") key: String, @Body body: UnmatchedIn): JsonObject
    @GET("app/calls/{id}/recording-url") suspend fun recordingUrl(@Path("id") callId: String): UrlOut
    @GET("app/calls/{id}/ai-suggestion") suspend fun aiSuggestion(@Path("id") callId: String): Response<AiSuggestionOut>

    // ---- work screens
    @GET("app/my-day") suspend fun myDay(): MyDay
    @GET("app/leads") suspend fun leads(
        @Query("q") q: String? = null,
        @Query("status") status: String? = null,
        @Query("temperature") temperature: String? = null,
        @Query("project_id") projectId: String? = null,
        @Query("source") source: String? = null,
        @Query("untouched_days") untouchedDays: Int? = null,
        @Query("sort") sort: String? = null,
        @Query("page") page: Int = 1,
        @Query("size") size: Int = 50,
    ): Page<Lead>
    @GET("app/leads/{id}") suspend fun lead(@Path("id") id: String): LeadDetail
    @PATCH("app/leads/{id}") suspend fun updateLead(@Path("id") id: String, @Body body: JsonObject): Lead
    @GET("app/followups") suspend fun followups(@Query("view") view: String, @Query("on") on: String? = null): CalendarOut
    @GET("app/calendar") suspend fun calendar(@Query("view") view: String, @Query("on") on: String? = null): CalendarOut
    @GET("app/me/performance") suspend fun performance(@Query("period") period: String): Performance
    @GET("app/me/leaderboard") suspend fun leaderboard(@Query("period") period: String = "week", @Query("metric") metric: String = "calls_made"): Leaderboard
    @GET("app/me/closes") suspend fun closes(@Query("period") period: String): Closes
    @GET("app/me/today") suspend fun today(): TodaySummary
    @GET("app/inbox") suspend fun inbox(@Query("page") page: Int = 1, @Query("size") size: Int = 50): Page<InboxItem>
    @POST("app/inbox/read") suspend fun inboxRead(@Body ids: List<String>): JsonObject
    @POST("app/inbox/read") suspend fun inboxReadAll(): JsonObject
    @POST("app/site-visits/{id}/photo-upload-url") suspend fun visitPhotoUrl(@Path("id") id: String): PresignedPut
}
