package app.diala.data.repo

import app.diala.data.local.AppDb
import app.diala.data.local.OutboxEntity
import app.diala.data.net.ApiException
import app.diala.data.net.DialaApi
import app.diala.data.net.DialaJson
import app.diala.data.net.api
import app.diala.data.net.parseError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

sealed interface SubmitResult {
    data class Sent(val body: JsonElement?) : SubmitResult
    data object Queued : SubmitResult
    data class Rejected(val error: ApiException) : SubmitResult
}

/**
 * Offline-first writes. Every user action is stored here first, then sent with a fixed
 * Idempotency-Key so retries never create duplicates (outcomes, follow-ups, notes, visits,
 * attendance, bookings, new leads, lead edits).
 */
@Singleton
class Outbox @Inject constructor(
    private val db: AppDb,
    private val client: OkHttpClient,
    @Named("plain") private val plain: OkHttpClient,
    @Named("baseUrl") private val base: String,
    private val apiService: DialaApi,
) {
    private val mutex = Mutex()
    private val jsonType = "application/json".toMediaType()

    suspend fun submit(kind: String, method: String, path: String, body: JsonElement?, label: String? = null,
                       filePath: String? = null): SubmitResult {
        val id = db.outbox().insert(OutboxEntity(kind = kind, method = method, path = path, body = body?.toString(),
            idempotencyKey = UUID.randomUUID().toString(), filePath = filePath, label = label))
        return mutex.withLock { sendOne(db.outbox().get(id) ?: return@withLock SubmitResult.Queued) }
    }

    /** Called by the sync worker and when the network returns. Returns how many are still queued. */
    suspend fun flush(): Int = mutex.withLock {
        for (e in db.outbox().due(System.currentTimeMillis())) sendOne(e)
        db.outbox().countNow()
    }

    private suspend fun sendOne(e: OutboxEntity): SubmitResult = withContext(Dispatchers.IO) {
        try {
            var bodyText = e.body
            if (e.filePath != null && e.kind == "visit_checkin") bodyText = uploadPhotoFirst(e)
            val reqBody = when (e.method) {
                "GET", "DELETE" -> null
                else -> (bodyText ?: "{}").toRequestBody(jsonType)
            }
            val req = Request.Builder().url("$base/api/v1/${e.path}").method(e.method, reqBody)
                .header("Idempotency-Key", e.idempotencyKey).build()
            client.newCall(req).execute().use { r ->
                val text = r.body?.string()
                when {
                    r.isSuccessful -> {
                        db.outbox().delete(e.id)
                        e.filePath?.let { runCatching { File(it).delete() } } // our own compressed photo copy only
                        SubmitResult.Sent(text?.takeIf { it.isNotBlank() }?.let { runCatching { DialaJson.parseToJsonElement(it) }.getOrNull() })
                    }
                    retryable(r.code, text) -> { backoff(e, "HTTP ${r.code}", r.header("Retry-After")?.toLongOrNull()); SubmitResult.Queued }
                    else -> {
                        db.outbox().delete(e.id)
                        SubmitResult.Rejected(parseError(r.code, text, requestId = r.header("X-Request-Id")))
                    }
                }
            }
        } catch (io: IOException) {
            if (io is ApiException && !retryable(io.status, null)) {
                db.outbox().delete(e.id); SubmitResult.Rejected(io)
            } else { backoff(e, io.javaClass.simpleName, null); SubmitResult.Queued }
        }
    }

    private suspend fun uploadPhotoFirst(e: OutboxEntity): String {
        val visitId = e.path.split("/").getOrNull(2) ?: error("bad path")
        val put = api { apiService.visitPhotoUrl(visitId) }
        val file = File(e.filePath!!)
        val b = Request.Builder().url(put.url).put(file.asRequestBody(put.headers["Content-Type"]?.toMediaType()))
        put.headers.forEach { (k, v) -> b.header(k, v) }
        plain.newCall(b.build()).execute().use { if (!it.isSuccessful) throw IOException("photo upload ${it.code}") }
        val obj = DialaJson.parseToJsonElement(e.body ?: "{}").jsonObject.toMutableMap()
        obj["photo_s3_key"] = JsonPrimitive(put.s3Key)
        return JsonObject(obj).toString()
    }

    private suspend fun backoff(e: OutboxEntity, err: String, retryAfterSec: Long?) {
        val steps = longArrayOf(2_000, 5_000, 15_000, 60_000, 15 * 60_000)
        val wait = retryAfterSec?.times(1000) ?: steps[minOf(e.attempts, steps.size - 1)]
        db.outbox().update(e.copy(attempts = e.attempts + 1, nextAttemptAt = System.currentTimeMillis() + wait, lastError = err))
    }

    companion object {
        /** 401 here means refresh failed offline-ish; keep it. Plain 4xx are not retried (section "Retry rules"). */
        fun retryable(code: Int, body: String?): Boolean = when {
            code == 401 || code == 408 || code == 429 || code >= 500 -> true
            code == 409 && (body?.contains("idempotency_in_progress") == true) -> true
            code == 403 && body != null && listOf("consent_required", "setup_required", "password_change_required")
                .any { body.contains(it) } -> true
            else -> false
        }
    }
}
