package app.diala.tracking

import android.content.Context
import android.media.MediaMetadataRetriever
import android.os.Environment
import android.util.Log
import app.diala.BuildConfig
import app.diala.data.local.AppDb
import app.diala.data.local.CallEntity
import app.diala.data.local.RecordingEntity
import app.diala.data.local.SecureStore
import app.diala.data.local.Settings
import app.diala.data.net.ApiException
import app.diala.data.net.AppConfig
import app.diala.data.net.CallLogEntry
import app.diala.data.net.DialaApi
import app.diala.data.net.HeartbeatIn
import app.diala.data.net.RecordingCompleteIn
import app.diala.data.net.SyncIn
import app.diala.data.net.UnmatchedIn
import app.diala.data.net.UploadUrlIn
import app.diala.data.net.api
import app.diala.data.repo.ConfigRepo
import app.diala.data.repo.Outbox
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/** A work-SIM call that just ended and needs an outcome. */
data class EndedCall(val callId: String, val number: String, val leadId: String?)

/**
 * The tracking engine (sections 7–9): call log → Room → /app/calls/sync; dialer recordings →
 * match → S3 → /app/recordings/complete; heartbeat; offline outbox flush. Safe to run from the
 * foreground service, WorkManager, the app and boot — one cycle at a time.
 */
@Singleton
class TrackingEngine @Inject constructor(
    @ApplicationContext private val ctx: Context,
    private val api: DialaApi,
    private val db: AppDb,
    private val settings: Settings,
    private val store: SecureStore,
    private val configRepo: ConfigRepo,
    private val outbox: Outbox,
    private val notifier: Notifier,
    @Named("plain") private val plain: OkHttpClient,
) {
    private val mutex = Mutex()
    private val _ended = MutableSharedFlow<EndedCall>(extraBufferCapacity = 4)
    val endedCalls: SharedFlow<EndedCall> = _ended

    suspend fun trackingActive(): Boolean = store.loggedIn &&
        settings.get(Settings.K.setupPassed) == true && settings.get(Settings.K.workSubId) != null

    /** One full pass. [heartbeat] forces a heartbeat even if one was sent recently. */
    suspend fun runCycle(heartbeat: Boolean = false, reason: String = "cycle"): Unit = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!store.loggedIn) return@withLock
            val cfg = runCatching { configRepo.current() }.getOrNull()
            val active = trackingActive() && cfg != null
            if (active) {
                step("calllog") { scanCallLog(cfg!!) }
                step("sync") { syncCalls(cfg!!) }
                step("recordings") { scanRecordings(cfg!!) }
                step("upload") { uploadRecordings() }
            }
            step("outbox") { outbox.flush() }
            if (active) {
                val last = settings.get(Settings.K.lastHeartbeat) ?: 0
                val every = (cfg!!.heartbeatSeconds.coerceAtLeast(300)) * 1000L - 60_000
                if (heartbeat || System.currentTimeMillis() - last > every) step("heartbeat") { sendHeartbeat() }
                step("stuck") { checkStuck() }
            }
            Log.d("Diala", "cycle done ($reason)")
        }
    }

    private suspend fun step(name: String, block: suspend () -> Unit) {
        try { block() } catch (e: Exception) {
            val code = (e as? ApiException)?.code ?: e.javaClass.simpleName
            val list = (settings.get(Settings.K.lastErrors)?.split(",").orEmpty() + "$name:$code").takeLast(10)
            settings.set(Settings.K.lastErrors, list.joinToString(","))
            Log.w("Diala", "step $name failed: $code")
        }
    }

    // ------------------------------------------------------------------ call log
    private suspend fun workSim(): Triple<Set<String>, Int?, Int?> {
        val ids = settings.get(Settings.K.workAccountIds)?.split("|")?.filter { it.isNotBlank() }?.toSet().orEmpty()
        return Triple(ids, settings.get(Settings.K.workSubId), settings.get(Settings.K.workSlot))
    }

    suspend fun scanCallLog(cfg: AppConfig): Int {
        val (ids, subId, slot) = workSim()
        if (subId == null) return 0
        val since = (settings.get(Settings.K.setupPassedAt) ?: System.currentTimeMillis()) - 60 * 60_000
        val cursor = settings.get(Settings.K.callCursor) ?: 0L
        val rows = Phone.readCallLog(ctx, cursor, maxOf(since, System.currentTimeMillis() - 24 * 3600_000))
        val iccKnown = ids.any { it.length > 12 }
        var changed = 0
        val upserts = mutableListOf<CallEntity>()
        for (r in rows) {
            if (r.date < since) continue
            if (!Logic.isWorkSim(r.accountId, ids, subId, slot, iccKnown)) continue // personal SIM: never stored, never sent
            if (cfg.trackWorkingHoursOnly && !Logic.inWorkingHours(r.date, cfg.workingHours, cfg.timezone)) continue
            val dir = Logic.direction(r.type) ?: continue
            val number = Logic.normalizeNumber(r.number) ?: continue
            val id = Logic.deviceCallId(r.rowId, r.date)
            val old = db.calls().get(id)
            if (old != null && old.duration == r.duration && old.direction == dir) continue
            upserts += (old?.copy(duration = r.duration, direction = dir, sent = false, rejectedReason = null)
                ?: CallEntity(id, r.rowId, number, dir, subId.toString(), slot, r.date, r.duration, null))
            changed++
        }
        if (upserts.isNotEmpty()) db.calls().upsert(upserts)
        rows.maxOfOrNull { it.rowId }?.let { if (it > cursor) settings.set(Settings.K.callCursor, it) }
        detectDeleted()
        return changed
    }

    /** Work-SIM rows we tracked in the last 30 days that vanished from the call log → reported in the heartbeat. */
    private suspend fun detectDeleted() {
        val since = System.currentTimeMillis() - 30L * 24 * 3600_000
        val tracked = db.calls().trackedSince(since).filter { !it.missingFromLog }
        if (tracked.isEmpty()) return
        val present = Phone.callLogIdsSince(ctx, since - 3600_000)
        if (present.isEmpty() && !Phone.has(ctx, android.Manifest.permission.READ_CALL_LOG)) return
        val gone = Logic.deletedIds(tracked.associate { it.deviceCallId to it.rowId }, present)
        if (gone.isNotEmpty()) db.calls().markMissing(gone)
    }

    suspend fun syncCalls(cfg: AppConfig) {
        val zone = runCatching { ZoneId.of(cfg.timezone) }.getOrDefault(ZoneId.systemDefault())
        while (true) {
            val batch = db.calls().unsent(minOf(cfg.syncBatchMax, 500))
            if (batch.isEmpty()) break
            val out = api {
                api.syncCalls(SyncIn(batch.map {
                    CallLogEntry(it.deviceCallId, it.number, it.direction, it.subscriptionId, it.simSlot,
                        OffsetDateTime.ofInstant(Instant.ofEpochMilli(it.startedAt), zone).toString(), it.duration, it.ringSeconds)
                }))
            }
            val byId = out.calls.associateBy { it.deviceCallId }
            val rejected = out.rejected.associate { it.deviceCallId to it.reason }
            // A call counts as sent only once the server returned its id or rejected it; anything it left
            // out stays queued for the next cycle (sync is idempotent by device_call_id), so its recording
            // can still be uploaded.
            val updated = batch.map { c ->
                val s = byId[c.deviceCallId]
                val reason = rejected[c.deviceCallId]
                c.copy(sent = s != null || reason != null, callId = s?.callId ?: c.callId,
                    leadId = s?.leadId ?: c.leadId, rejectedReason = reason)
            }
            db.calls().upsert(updated)
            settings.set(Settings.K.lastCallSync, System.currentTimeMillis())
            if (updated.any { !it.sent }) break
            if (batch.size < minOf(cfg.syncBatchMax, 500)) break
        }
    }

    // ------------------------------------------------------------------ recordings
    suspend fun recordingFolders(cfg: AppConfig?): List<File> {
        val root = Environment.getExternalStorageDirectory()
        val saved = settings.get(Settings.K.recordingFolder)?.let { listOf(it) }.orEmpty()
        return (saved + cfg?.recording?.paths.orEmpty() + Logic.DEFAULT_FOLDERS).distinct()
            .map { if (it.startsWith("/")) File(it) else File(root, it) }
            .filter { it.isDirectory }
    }

    private fun audioFiles(dir: File, depth: Int = 0): List<File> {
        val kids = runCatching { dir.listFiles() }.getOrNull().orEmpty()
        return kids.flatMap { f ->
            when {
                f.isFile && f.extension.lowercase() in Logic.AUDIO_EXT -> listOf(f)
                f.isDirectory && depth < 1 -> audioFiles(f, depth + 1)
                else -> emptyList()
            }
        }
    }

    fun durationSeconds(f: File): Int? = runCatching {
        MediaMetadataRetriever().use { m ->
            m.setDataSource(f.absolutePath)
            m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.div(1000)?.toInt()
        }
    }.getOrNull()

    /** Newest audio file in the recording folders (setup wizard's test-call check). */
    suspend fun newestRecording(after: Long): File? = recordingFolders(configRepo.config.value)
        .flatMap { audioFiles(it) }.filter { it.lastModified() >= after }.maxByOrNull { it.lastModified() }

    suspend fun scanRecordings(cfg: AppConfig): Int {
        if (!Phone.storageOk(ctx)) return 0
        val since = (settings.get(Settings.K.setupPassedAt) ?: return 0) - 10 * 60_000
        val zone = ZoneId.systemDefault()
        var found = 0
        for (dir in recordingFolders(cfg)) {
            for (f in audioFiles(dir)) {
                val mod = f.lastModified()
                if (mod < since || System.currentTimeMillis() - mod < 45_000) continue // old, or still being written
                if (db.recordings().get(f.absolutePath) != null) continue
                val meta = Logic.parseFileName(f.name, cfg.recording.filenamePatterns, zone)
                val ts = meta.timestamp ?: mod
                val dur = durationSeconds(f)
                val calls = db.calls().between(ts - 3 * 3600_000, ts + 3600_000)
                    .map { Logic.CallRef(it.deviceCallId, it.number, it.startedAt, it.duration) }
                val hit = Logic.match(ts, meta.number, dur, calls) ?: if (meta.timestamp != null) Logic.match(mod, meta.number, dur, calls) else null
                val state = when {
                    hit != null -> "pending"
                    Logic.nearWorkCall(ts, calls) -> "unmatched"
                    else -> "ignored" // personal-SIM call or unrelated audio: never uploaded
                }
                db.recordings().insert(RecordingEntity(f.absolutePath, f.name, f.length(), ts, dur, meta.number, hit?.deviceCallId, state))
                if (state == "unmatched") reportUnmatched(f, ts, dur, "no work-SIM call within 90 s")
                if (hit != null && settings.get(Settings.K.recordingFolder) == null) settings.set(Settings.K.recordingFolder, dir.absolutePath)
                found++
            }
        }
        db.recordings().prune(System.currentTimeMillis() - 3L * 24 * 3600_000)
        return found
    }

    private suspend fun reportUnmatched(f: File, ts: Long, dur: Int?, reason: String) {
        runCatching {
            api { api.recordingUnmatched(UUID.nameUUIDFromBytes(f.absolutePath.toByteArray()).toString(),
                UnmatchedIn(f.name, Instant.ofEpochMilli(ts).toString(), f.length(), dur, f.parent, reason)) }
        }
    }

    suspend fun uploadRecordings() {
        val now = System.currentTimeMillis()
        for (r in db.recordings().due(now)) {
            val call = r.deviceCallId?.let { db.calls().get(it) }
            val callId = call?.callId
            if (callId == null) { // not synced yet: try after the next sync
                db.recordings().upsert(r.copy(nextAttemptAt = now + 60_000)); continue
            }
            val file = File(r.path)
            if (!file.exists()) { db.recordings().upsert(r.copy(state = "rejected", lastError = "file gone")); continue }
            try {
                db.recordings().upsert(r.copy(state = "uploading"))
                val mime = Logic.mimeFor(r.fileName)
                val put = api { api.recordingUploadUrl(UploadUrlIn(callId, r.fileName, mime, file.length())) }
                val b = Request.Builder().url(put.url).put(file.asRequestBody(put.headers["Content-Type"]?.toMediaTypeOrNull()))
                put.headers.forEach { (k, v) -> b.header(k, v) } // exactly the signed headers; never our auth headers
                plain.newCall(b.build()).execute().use { if (!it.isSuccessful) throw IOException("put ${it.code}") }
                api { api.recordingComplete(RecordingCompleteIn(callId, put.s3Key, file.length(), r.durationSeconds ?: call.duration,
                    r.fileName, Instant.ofEpochMilli(r.fileTimestamp).toString())) }
                db.recordings().upsert(r.copy(state = "uploaded", uploadedAt = System.currentTimeMillis(), lastError = null))
            } catch (e: ApiException) {
                when {
                    e.code == "recording_unmatched" -> {
                        reportUnmatched(file, r.fileTimestamp, r.durationSeconds, "server could not match")
                        db.recordings().upsert(r.copy(state = "unmatched", lastError = e.code))
                    }
                    e.status in 400..499 && e.status !in listOf(401, 403, 408, 409, 429) ->
                        db.recordings().upsert(r.copy(state = "rejected", lastError = e.code))
                    else -> db.recordings().upsert(r.copy(state = "failed", attempts = r.attempts + 1,
                        nextAttemptAt = now + Logic.recordingBackoffMs(r.attempts), lastError = e.code))
                }
            } catch (e: Exception) { // network, expired URL (403 from storage) → new URL next time
                db.recordings().upsert(r.copy(state = "failed", attempts = r.attempts + 1,
                    nextAttemptAt = now + Logic.recordingBackoffMs(r.attempts), lastError = e.javaClass.simpleName))
            }
        }
    }

    private suspend fun checkStuck() {
        val oldest = db.recordings().oldestPending()
        val n = db.recordings().pendingNow()
        if (oldest != null && n > 0 && System.currentTimeMillis() - oldest > 2 * 3600_000) notifier.recordingsStuck(n) else notifier.clearStuck()
    }

    // ------------------------------------------------------------------ heartbeat
    suspend fun health(): HeartbeatIn {
        val perms = Phone.permissions(ctx)
        val subId = settings.get(Settings.K.workSubId)
        val folderFound = recordingFolders(configRepo.config.value).isNotEmpty()
        val missing = db.calls().deletedToReport()
        return HeartbeatIn(
            permissions = perms,
            recorderEnabled = folderFound && settings.get(Settings.K.recorderConfirmed) == true,
            batteryOptimisationOff = Phone.batteryOptimisationOff(ctx),
            autostartOk = settings.get(Settings.K.autostartConfirmed),
            storageFreeMb = Phone.freeStorageMb(),
            recordingsPending = db.recordings().pendingNow(),
            appVersion = BuildConfig.VERSION_CODE,
            network = Phone.network(ctx),
            workSimPresent = subId != null && Phone.sims(ctx).any { it.subId == subId },
            deviceTime = OffsetDateTime.now().toString(),
            batteryPct = Phone.batteryPct(ctx),
            deletedCallLogIds = missing.map { it.deviceCallId },
        )
    }

    suspend fun sendHeartbeat() {
        val hb = health()
        val out = api { api.heartbeat(hb) }
        if (hb.deletedCallLogIds.isNotEmpty()) db.calls().markDeletedReported(hb.deletedCallLogIds)
        settings.set(Settings.K.lastHeartbeat, System.currentTimeMillis())
        settings.set(Settings.K.tamperFlags, out.tamperFlags.joinToString(","))
        if (!out.setupPassed) settings.set(Settings.K.setupPassed, false)
        val lost = hb.permissions["call_log"] == false || hb.permissions["phone_state"] == false || hb.permissions["storage"] == false
        settings.set(Settings.K.permissionsLost, lost)
        if (lost) notifier.trackingStopped(ctx.getString(app.diala.R.string.notif_stopped_permissions)) else notifier.clearStopped()
    }

    // ------------------------------------------------------------------ after a call
    /** Called a few seconds after a call ends: sync now, then ask for the outcome of the newest work call. */
    suspend fun onCallEnded(appVisible: Boolean) {
        runCycle(reason = "call-ended")
        val recent = db.calls().between(System.currentTimeMillis() - 10 * 60_000, System.currentTimeMillis() + 60_000)
            .filter { it.callId != null && !it.outcomeLogged && it.direction in setOf("outgoing", "incoming") }
            .maxByOrNull { it.startedAt } ?: return
        val e = EndedCall(recent.callId!!, recent.number, recent.leadId)
        if (appVisible) _ended.tryEmit(e) else notifier.logOutcome(e.callId, e.number)
    }

    /** The app came to the foreground: offer the sheet for a call started from Diala that has no outcome yet. */
    suspend fun pendingAfterDial(): EndedCall? {
        val at = settings.get(Settings.K.lastDialedAt) ?: return null
        if (System.currentTimeMillis() - at > 30 * 60_000) return null
        val number = settings.get(Settings.K.lastDialedNumber) ?: return null
        val c = db.calls().between(at - 60_000, System.currentTimeMillis() + 60_000)
            .filter { it.callId != null && !it.outcomeLogged && Logic.sameNumber(it.number, number) }
            .maxByOrNull { it.startedAt } ?: return null
        settings.set(Settings.K.lastDialedAt, null)
        return EndedCall(c.callId!!, c.number, c.leadId ?: settings.get(Settings.K.lastDialedLeadId))
    }

    suspend fun outcomeLogged(callId: String) { db.calls().markOutcome(callId); notifier.cancelOutcome(callId) }
}
