package app.diala.data.net

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

// ---------------------------------------------------------------- errors
@Serializable
data class ErrorEnvelope(val error: ErrorBody? = null)

@Serializable
data class ErrorBody(val code: String = "", val message: String = "", val details: JsonElement? = null)

// ---------------------------------------------------------------- auth
@Serializable
data class LoginIn(
    val email: String,
    val password: String,
    val client: String = "app",
    @SerialName("device_id") val deviceId: String,
    val model: String,
    val manufacturer: String,
    @SerialName("android_version") val androidVersion: String,
    @SerialName("app_version") val appVersion: Int,
)

@Serializable
data class TokensOut(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("must_change_password") val mustChangePassword: Boolean = false,
    val user: UserOut? = null,
)

@Serializable
data class UserOut(
    val id: String,
    val name: String = "",
    val email: String = "",
    val role: String = "",
    @SerialName("must_change_password") val mustChangePassword: Boolean = false,
    @SerialName("work_sim_number") val workSimNumber: String? = null,
    val language: String? = null,
)

@Serializable
data class MeOut(val user: UserOut, @SerialName("whatsapp_enabled") val whatsappEnabled: Boolean = false)

@Serializable
data class RefreshIn(@SerialName("refresh_token") val refreshToken: String)

@Serializable
data class LogoutIn(@SerialName("refresh_token") val refreshToken: String)

@Serializable
data class PasswordChangeIn(
    @SerialName("current_password") val currentPassword: String,
    @SerialName("new_password") val newPassword: String,
)

@Serializable
data class DeviceRegisterIn(
    val model: String,
    val manufacturer: String,
    @SerialName("android_version") val androidVersion: String,
    @SerialName("app_version") val appVersion: Int,
)

@Serializable
data class DeviceOut(@SerialName("device_id") val deviceId: String? = null, val status: String = "active",
                     @SerialName("setup_passed") val setupPassed: Boolean = false)

@Serializable
data class VersionCheck(
    @SerialName("min_version") val minVersion: Int = 0,
    @SerialName("latest_version_code") val latestVersionCode: Int? = null,
    @SerialName("latest_version_name") val latestVersionName: String? = null,
    @SerialName("force_update") val forceUpdate: Boolean = false,
    @SerialName("update_required") val updateRequired: Boolean = false,
    @SerialName("apk_url") val apkUrl: String? = null,
    @SerialName("apk_sha256") val apkSha256: String? = null,
    @SerialName("apk_size_bytes") val apkSizeBytes: Long? = null,
    val notes: String? = null,
)

// ---------------------------------------------------------------- config / consent / setup
@Serializable
data class DayHours(val start: String = "09:30", val end: String = "18:30", val off: Boolean = false)

@Serializable
data class WorkSim(val number: String? = null, @SerialName("subscription_id") val subscriptionId: String? = null)

@Serializable
data class RecordingCfg(
    val supported: Boolean? = null,
    val paths: List<String> = emptyList(),
    @SerialName("filename_patterns") val filenamePatterns: List<String> = emptyList(),
    val notes: String? = null,
)

@Serializable
data class ConsentState(val version: String = "v1", val accepted: Boolean = false)

@Serializable
data class AiPoll(@SerialName("interval_seconds") val intervalSeconds: Int = 5, @SerialName("max_seconds") val maxSeconds: Int = 120)

@Serializable
data class ProjectRef(val id: String, val name: String, val location: String? = null)

@Serializable
data class StatusDef(val name: String, val colour: String = "blue", @SerialName("is_closed") val isClosed: Boolean = false)

@Serializable
data class AppConfig(
    val timezone: String = "Asia/Kolkata",
    @SerialName("working_hours") val workingHours: Map<String, DayHours> = emptyMap(),
    @SerialName("track_working_hours_only") val trackWorkingHoursOnly: Boolean = false,
    @SerialName("work_sim") val workSim: WorkSim = WorkSim(),
    val language: String? = null,
    val recording: RecordingCfg = RecordingCfg(),
    @SerialName("recording_consent_line") val recordingConsentLine: String? = null,
    val consent: ConsentState = ConsentState(),
    @SerialName("setup_passed") val setupPassed: Boolean = false,
    @SerialName("leaderboard_visible") val leaderboardVisible: Boolean = true,
    @SerialName("whatsapp_enabled") val whatsappEnabled: Boolean = false,
    @SerialName("heartbeat_seconds") val heartbeatSeconds: Int = 900,
    @SerialName("sync_batch_max") val syncBatchMax: Int = 500,
    @SerialName("ai_suggestion_poll") val aiPoll: AiPoll = AiPoll(),
    @SerialName("diala_intro") val dialaIntro: String? = null,
    val projects: List<ProjectRef> = emptyList(),
    @SerialName("lead_statuses") val leadStatuses: List<StatusDef> = emptyList(),
    @SerialName("result_tags") val resultTags: List<String> = emptyList(),
    @SerialName("lost_reasons") val lostReasons: List<String> = emptyList(),
)

@Serializable
data class ConsentText(val version: String = "v1", val text: String = "", val accepted: Boolean = false)

@Serializable
data class ConsentIn(@SerialName("text_version") val textVersion: String)

@Serializable
data class SetupCheckIn(
    val permissions: Map<String, Boolean>,
    @SerialName("recorder_enabled") val recorderEnabled: Boolean,
    @SerialName("battery_optimisation_off") val batteryOptimisationOff: Boolean,
    @SerialName("autostart_ok") val autostartOk: Boolean?,
    @SerialName("work_sim_detected") val workSimDetected: Boolean,
    @SerialName("work_sim_subscription_id") val workSimSubscriptionId: String?,
    @SerialName("work_sim_slot") val workSimSlot: Int?,
    @SerialName("test_recording_found") val testRecordingFound: Boolean?,
    @SerialName("recording_path") val recordingPath: String?,
)

@Serializable
data class SetupCheckOut(val passed: Boolean, @SerialName("failed_checks") val failedChecks: List<String> = emptyList())

@Serializable
data class HeartbeatIn(
    val permissions: Map<String, Boolean>,
    @SerialName("recorder_enabled") val recorderEnabled: Boolean,
    @SerialName("battery_optimisation_off") val batteryOptimisationOff: Boolean,
    @SerialName("autostart_ok") val autostartOk: Boolean?,
    @SerialName("storage_free_mb") val storageFreeMb: Int,
    @SerialName("recordings_pending") val recordingsPending: Int,
    @SerialName("app_version") val appVersion: Int,
    val network: String,
    @SerialName("work_sim_present") val workSimPresent: Boolean,
    @SerialName("device_time") val deviceTime: String,
    @SerialName("battery_pct") val batteryPct: Int?,
    @SerialName("deleted_call_log_ids") val deletedCallLogIds: List<String>,
)

@Serializable
data class HeartbeatOut(
    @SerialName("next_heartbeat_seconds") val nextHeartbeatSeconds: Int = 900,
    @SerialName("tamper_flags") val tamperFlags: List<String> = emptyList(),
    @SerialName("setup_passed") val setupPassed: Boolean = true,
)

@Serializable
data class TrackingInfo(
    val tracked: List<String> = emptyList(),
    @SerialName("not_tracked") val notTracked: List<String> = emptyList(),
    @SerialName("working_hours_only") val workingHoursOnly: Boolean = false,
    @SerialName("work_sim") val workSim: String? = null,
    @SerialName("consent_text") val consentText: String? = null,
    @SerialName("consent_version") val consentVersion: String? = null,
    @SerialName("consent_accepted_at") val consentAcceptedAt: String? = null,
)

@Serializable
data class HealthItem(val item: String, val ok: Boolean)

@Serializable
data class HealthChecklist(
    val colour: String = "grey",
    @SerialName("colour_reason") val colourReason: String? = null,
    val items: List<HealthItem> = emptyList(),
    @SerialName("tamper_flags") val tamperFlags: List<String> = emptyList(),
    @SerialName("capture_rate_7d") val captureRate7d: Double? = null,
)

// ---------------------------------------------------------------- calls / recordings
@Serializable
data class CallLogEntry(
    @SerialName("device_call_id") val deviceCallId: String,
    val number: String,
    val direction: String,
    @SerialName("subscription_id") val subscriptionId: String?,
    @SerialName("sim_slot") val simSlot: Int?,
    @SerialName("started_at") val startedAt: String,
    val duration: Int,
    @SerialName("ring_seconds") val ringSeconds: Int? = null,
)

@Serializable
data class SyncIn(val calls: List<CallLogEntry>)

@Serializable
data class SyncedCall(
    @SerialName("device_call_id") val deviceCallId: String,
    @SerialName("call_id") val callId: String,
    @SerialName("lead_id") val leadId: String? = null,
    @SerialName("recording_expected") val recordingExpected: Boolean = false,
)

@Serializable
data class Rejected(@SerialName("device_call_id") val deviceCallId: String, val reason: String)

@Serializable
data class SyncOut(
    val accepted: Int = 0,
    val updated: Int = 0,
    val rejected: List<Rejected> = emptyList(),
    val calls: List<SyncedCall> = emptyList(),
)

@Serializable
data class UploadUrlIn(
    @SerialName("call_id") val callId: String,
    @SerialName("file_name") val fileName: String,
    @SerialName("content_type") val contentType: String,
    @SerialName("size_bytes") val sizeBytes: Long,
)

@Serializable
data class PresignedPut(
    val url: String,
    val method: String = "PUT",
    val headers: Map<String, String> = emptyMap(),
    @SerialName("s3_key") val s3Key: String,
    @SerialName("expires_in") val expiresIn: Int = 900,
)

@Serializable
data class RecordingCompleteIn(
    @SerialName("call_id") val callId: String?,
    @SerialName("s3_key") val s3Key: String,
    @SerialName("size_bytes") val sizeBytes: Long,
    @SerialName("duration_seconds") val durationSeconds: Int?,
    @SerialName("file_name") val fileName: String,
    @SerialName("file_timestamp") val fileTimestamp: String,
)

@Serializable
data class RecordingCompleteOut(@SerialName("call_id") val callId: String? = null, val matched: Boolean = true)

@Serializable
data class UnmatchedIn(
    @SerialName("file_name") val fileName: String,
    @SerialName("file_timestamp") val fileTimestamp: String?,
    @SerialName("size_bytes") val sizeBytes: Long?,
    @SerialName("duration_seconds") val durationSeconds: Int?,
    val path: String?,
    val reason: String?,
)

@Serializable
data class UrlOut(val url: String, @SerialName("expires_in") val expiresIn: Int = 900)

// ---------------------------------------------------------------- after-call
@Serializable
data class OutcomeIn(
    @SerialName("result_tag") val resultTag: String?,
    val status: String?,
    val temperature: String?,
    @SerialName("lost_reason") val lostReason: String?,
    @SerialName("next_followup_at") val nextFollowupAt: String?,
    @SerialName("followup_type") val followupType: String = "call",
    val note: String?,
    val fields: Map<String, JsonElement>? = null,
)

@Serializable
data class AiSuggestionOut(
    val available: Boolean = false,
    val status: String? = null,
    val reason: String? = null,
    val suggestion: AiSuggestion? = null,
    @SerialName("retry_after_seconds") val retryAfterSeconds: Int? = null,
)

@Serializable
data class AiSuggestion(
    val summary: String? = null,
    @SerialName("customer_intent") val customerIntent: String? = null,
    @SerialName("suggested_result_tag") val suggestedResultTag: String? = null,
    val status: String? = null,
    val temperature: String? = null,
    @SerialName("next_followup_at") val nextFollowupAt: String? = null,
    @SerialName("site_visit_requested_at") val siteVisitRequestedAt: String? = null,
    @SerialName("next_step") val nextStep: String? = null,
    val objections: List<String> = emptyList(),
    @SerialName("field_suggestions") val fieldSuggestions: Map<String, JsonElement> = emptyMap(),
    @SerialName("hot_lead") val hotLead: Boolean = false,
    @SerialName("conversation_present") val conversationPresent: Boolean = true,
)

// ---------------------------------------------------------------- leads
@Serializable
data class Lead(
    val id: String,
    val name: String? = null,
    val phone: String = "",
    @SerialName("alt_phone") val altPhone: String? = null,
    val email: String? = null,
    val source: String? = null,
    @SerialName("project_id") val projectId: String? = null,
    val owner: String? = null,
    val status: String = "New",
    val temperature: String? = null,
    @SerialName("lost_reason") val lostReason: String? = null,
    @SerialName("is_shared") val isShared: Boolean = false,
    @SerialName("hot_flag") val hotFlag: Boolean = false,
    @SerialName("last_contact_at") val lastContactAt: String? = null,
    @SerialName("next_followup_at") val nextFollowupAt: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    val colour: String = "grey",
    @SerialName("colour_reason") val colourReason: String? = null,
    @SerialName("budget_min") val budgetMin: Double? = null,
    @SerialName("budget_max") val budgetMax: Double? = null,
    val bhk: String? = null,
    val purpose: String? = null,
    @SerialName("location_pref") val locationPref: String? = null,
    @SerialName("best_time_to_call") val bestTimeToCall: String? = null,
    @SerialName("last_summary") val lastSummary: String? = null,
    @SerialName("next_step") val nextStep: String? = null,
    @SerialName("merged_into_existing") val mergedIntoExisting: Boolean = false,
)

@Serializable
data class Page<T>(
    val items: List<T> = emptyList(),
    val page: Int = 1,
    val total: Int = 0,
    @SerialName("has_more") val hasMore: Boolean = false,
    val unread: Int? = null,
)

@Serializable
data class LeadDetail(val lead: Lead, val items: List<JsonObject> = emptyList())

@Serializable
data class LeadCreateIn(
    val name: String?,
    val phone: String,
    val source: String?,
    @SerialName("project_id") val projectId: String?,
    @SerialName("budget_min") val budgetMin: Double?,
    @SerialName("budget_max") val budgetMax: Double?,
    val bhk: String?,
    val purpose: String?,
    @SerialName("location_pref") val locationPref: String?,
)

@Serializable
data class NoteIn(@SerialName("lead_id") val leadId: String?, @SerialName("call_id") val callId: String? = null, val body: String)

// ---------------------------------------------------------------- follow-ups / calendar / visits
@Serializable
data class Followup(
    val id: String,
    @SerialName("lead_id") val leadId: String,
    @SerialName("lead_name") val leadName: String? = null,
    @SerialName("lead_phone") val leadPhone: String? = null,
    val type: String = "call",
    @SerialName("due_at") val dueAt: String,
    val status: String = "pending",
    val note: String? = null,
    val colour: String = "blue",
    @SerialName("colour_reason") val colourReason: String? = null,
)

@Serializable
data class CalendarEvent(
    val kind: String = "followup",
    val id: String,
    @SerialName("lead_id") val leadId: String? = null,
    @SerialName("lead_name") val leadName: String? = null,
    @SerialName("lead_phone") val leadPhone: String? = null,
    val type: String? = null,
    @SerialName("due_at") val dueAt: String? = null,
    @SerialName("scheduled_at") val scheduledAt: String? = null,
    val status: String? = null,
    val outcome: String? = null,
    @SerialName("checkin_at") val checkinAt: String? = null,
    val note: String? = null,
    val colour: String = "blue",
    @SerialName("colour_reason") val colourReason: String? = null,
) {
    val at: String? get() = dueAt ?: scheduledAt
}

@Serializable
data class CalendarOut(val view: String = "week", val from: String? = null, val to: String? = null,
                       val events: List<CalendarEvent> = emptyList())

@Serializable
data class FollowupIn(@SerialName("lead_id") val leadId: String, val type: String = "call",
                      @SerialName("due_at") val dueAt: String, val note: String? = null)

@Serializable
data class RescheduleIn(@SerialName("due_at") val dueAt: String, val note: String? = null)

@Serializable
data class SiteVisitIn(@SerialName("lead_id") val leadId: String, @SerialName("project_id") val projectId: String?,
                       @SerialName("scheduled_at") val scheduledAt: String, val note: String? = null)

@Serializable
data class SiteVisit(
    val id: String,
    @SerialName("lead_id") val leadId: String,
    @SerialName("lead_name") val leadName: String? = null,
    @SerialName("scheduled_at") val scheduledAt: String,
    @SerialName("checkin_at") val checkinAt: String? = null,
    val outcome: String? = null,
    val colour: String = "blue",
    @SerialName("colour_reason") val colourReason: String? = null,
)

@Serializable
data class CheckinIn(val lat: Double, val lng: Double, @SerialName("photo_s3_key") val photoS3Key: String?)

@Serializable
data class VisitOutcomeIn(val outcome: String, val note: String?, @SerialName("next_followup_at") val nextFollowupAt: String?)

@Serializable
data class BookingIn(@SerialName("lead_id") val leadId: String, @SerialName("project_id") val projectId: String?,
                     val unit: String?, @SerialName("booking_value") val bookingValue: Double)

@Serializable
data class AttendanceIn(val lat: Double? = null, val lng: Double? = null)

@Serializable
data class Attendance(val date: String? = null, @SerialName("checkin_at") val checkinAt: String? = null,
                      @SerialName("checkout_at") val checkoutAt: String? = null)

// ---------------------------------------------------------------- My Day / Me / Inbox
@Serializable
data class Progress(
    @SerialName("calls_made") val callsMade: Int = 0,
    @SerialName("calls_target") val callsTarget: Double? = null,
    val connected: Int = 0,
    @SerialName("talk_seconds") val talkSeconds: Int = 0,
    @SerialName("followups_due") val followupsDue: Int = 0,
    @SerialName("followups_done") val followupsDone: Int = 0,
    @SerialName("site_visits_today") val siteVisitsToday: Int? = null,
    val colour: String = "grey",
    @SerialName("colour_reason") val colourReason: String? = null,
    val nudge: String? = null,
)

@Serializable
data class TodoLead(val id: String? = null, val name: String? = null, val phone: String? = null,
                    val status: String? = null, val temperature: String? = null,
                    @SerialName("best_time_to_call") val bestTimeToCall: String? = null)

@Serializable
data class TodoItem(
    val kind: String,
    val priority: Int = 9,
    @SerialName("call_id") val callId: String? = null,
    @SerialName("followup_id") val followupId: String? = null,
    val at: String? = null,
    @SerialName("due_at") val dueAt: String? = null,
    @SerialName("waiting_minutes") val waitingMinutes: Int? = null,
    val phone: String? = null,
    val lead: TodoLead? = null,
    val colour: String = "blue",
    @SerialName("colour_reason") val colourReason: String? = null,
)

@Serializable
data class Banner(val type: String = "alert", val message: String = "", val colour: String? = null,
                  @SerialName("lead_id") val leadId: String? = null)

@Serializable
data class MyDay(
    val date: String? = null,
    val greeting: String? = null,
    val progress: Progress = Progress(),
    val todo: List<TodoItem> = emptyList(),
    val banners: List<Banner> = emptyList(),
    @SerialName("morning_plan") val morningPlan: JsonObject? = null,
    @SerialName("evening_summary") val eveningSummary: JsonObject? = null,
    val attendance: Attendance? = null,
)

@Serializable
data class Performance(val period: String = "week", val from: String? = null, val to: String? = null,
                       val metrics: Map<String, JsonElement> = emptyMap(), val series: List<JsonObject> = emptyList())

@Serializable
data class BoardRow(@SerialName("user_id") val userId: String, val name: String, val value: Double = 0.0, val rank: Int = 0)

@Serializable
data class Leaderboard(val metric: String = "calls_made", val period: String = "today", val rows: List<BoardRow> = emptyList(),
                       val me: BoardRow? = null, val badges: List<String> = emptyList())

@Serializable
data class CloseItem(val id: String, @SerialName("lead_id") val leadId: String? = null, val unit: String? = null,
                     @SerialName("booking_value") val bookingValue: Double = 0.0, @SerialName("booked_on") val bookedOn: String? = null,
                     @SerialName("commission_amount") val commissionAmount: Double = 0.0, val cancelled: Boolean = false,
                     val colour: String = "green")

@Serializable
data class CloseTarget(val bookings: Double? = null, @SerialName("booking_value") val bookingValue: Double? = null,
                       @SerialName("achieved_pct") val achievedPct: Double? = null)

@Serializable
data class Closes(val period: String = "month", val bookings: Int = 0, @SerialName("booking_value") val bookingValue: Double = 0.0,
                  val commission: Double = 0.0, val target: CloseTarget? = null, val items: List<CloseItem> = emptyList())

@Serializable
data class SummarySection(val title: String = "", val kind: String = "stats", val items: JsonElement? = null)

@Serializable
data class TodaySummary(val title: String? = null, val voice: String? = null, val intro: String? = null,
                        val sections: List<SummarySection> = emptyList())

@Serializable
data class InboxItem(val id: String, val type: String = "", val title: String = "", val payload: JsonObject = JsonObject(emptyMap()),
                     @SerialName("created_at") val createdAt: String? = null, @SerialName("read_at") val readAt: String? = null)

@Serializable
data class InboxReadIn(val ids: List<String>? = null, val all: Boolean = false)
