package app.diala.data.repo

import app.diala.data.local.Settings
import app.diala.data.net.AttendanceIn
import app.diala.data.net.BookingIn
import app.diala.data.net.CheckinIn
import app.diala.data.net.DialaJson
import app.diala.data.net.FollowupIn
import app.diala.data.net.LeadCreateIn
import app.diala.data.net.NoteIn
import app.diala.data.net.OutcomeIn
import app.diala.data.net.RescheduleIn
import app.diala.data.net.SiteVisitIn
import app.diala.data.net.VisitOutcomeIn
import app.diala.tracking.TrackingEngine
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.time.LocalDate
import java.time.OffsetDateTime
import javax.inject.Inject
import javax.inject.Singleton

/** All user writes. Each goes through the outbox (stored first, idempotent, retried). */
@Singleton
class Actions @Inject constructor(
    private val outbox: Outbox,
    private val engine: TrackingEngine,
    private val settings: Settings,
) {
    private fun <T> enc(ser: KSerializer<T>, v: T): JsonElement = DialaJson.encodeToJsonElement(ser, v)

    suspend fun outcome(callId: String, body: OutcomeIn): SubmitResult {
        val r = outbox.submit("outcome", "POST", "app/calls/$callId/outcome", enc(OutcomeIn.serializer(), body), "Outcome")
        if (r !is SubmitResult.Rejected) engine.outcomeLogged(callId)
        return r
    }

    suspend fun followup(body: FollowupIn) = outbox.submit("followup", "POST", "app/followups", enc(FollowupIn.serializer(), body), "Follow-up")
    suspend fun reschedule(id: String, dueAt: String, note: String? = null) =
        outbox.submit("reschedule", "POST", "app/followups/$id/reschedule", enc(RescheduleIn.serializer(), RescheduleIn(dueAt, note)), "Reschedule")
    suspend fun complete(id: String) = outbox.submit("complete", "POST", "app/followups/$id/complete", null, "Follow-up done")
    suspend fun note(leadId: String, body: String) = outbox.submit("note", "POST", "app/notes", enc(NoteIn.serializer(), NoteIn(leadId, null, body)), "Note")
    suspend fun createLead(body: LeadCreateIn) = outbox.submit("lead", "POST", "app/leads", enc(LeadCreateIn.serializer(), body), "New lead")
    suspend fun updateLead(id: String, patch: JsonObject) = outbox.submit("lead_update", "PATCH", "app/leads/$id", patch, "Lead update")
    suspend fun bookVisit(body: SiteVisitIn) = outbox.submit("visit", "POST", "app/site-visits", enc(SiteVisitIn.serializer(), body), "Site visit")
    suspend fun checkin(visitId: String, lat: Double, lng: Double, photoPath: String?) = outbox.submit("visit_checkin", "POST",
        "app/site-visits/$visitId/checkin", enc(CheckinIn.serializer(), CheckinIn(lat, lng, null)), "Site visit check-in", filePath = photoPath)
    suspend fun visitOutcome(visitId: String, body: VisitOutcomeIn) =
        outbox.submit("visit_outcome", "POST", "app/site-visits/$visitId/outcome", enc(VisitOutcomeIn.serializer(), body), "Visit outcome")
    suspend fun booking(body: BookingIn) = outbox.submit("booking", "POST", "app/bookings", enc(BookingIn.serializer(), body), "Booking")

    suspend fun checkIn(lat: Double?, lng: Double?): SubmitResult {
        val r = outbox.submit("attendance", "POST", "app/attendance/check-in", enc(AttendanceIn.serializer(), AttendanceIn(lat, lng)), "Check-in")
        if (r !is SubmitResult.Rejected) {
            settings.set(Settings.K.attendanceDate, LocalDate.now().toString())
            settings.set(Settings.K.checkinAt, OffsetDateTime.now().toString())
        }
        return r
    }

    suspend fun checkOut(): SubmitResult {
        val r = outbox.submit("attendance", "POST", "app/attendance/check-out", JsonObject(emptyMap()), "Check-out")
        if (r !is SubmitResult.Rejected) settings.set(Settings.K.checkoutAt, OffsetDateTime.now().toString())
        return r
    }

    /** Remember the call placed from Diala so its outcome sheet opens when the user returns. */
    suspend fun dialed(leadId: String?, number: String) {
        settings.set(Settings.K.lastDialedLeadId, leadId)
        settings.set(Settings.K.lastDialedNumber, number)
        settings.set(Settings.K.lastDialedAt, System.currentTimeMillis())
    }
}
