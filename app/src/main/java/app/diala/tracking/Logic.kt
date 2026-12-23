package app.diala.tracking

import app.diala.data.net.DayHours
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/** Pure tracking rules (no Android APIs) — covered by unit tests. */
object Logic {

    // ------------------------------------------------------------ numbers
    /** E.164 with +91 default. Returns null for empty / private numbers. */
    fun normalizeNumber(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val plus = raw.trim().startsWith("+")
        val digits = raw.filter { it.isDigit() }
        if (digits.isEmpty()) return null
        return when {
            plus -> "+$digits"
            digits.length == 10 -> "+91$digits"
            digits.length == 11 && digits.startsWith("0") -> "+91${digits.drop(1)}"
            digits.length == 12 && digits.startsWith("91") -> "+$digits"
            digits.length > 12 && digits.startsWith("00") -> "+${digits.drop(2)}"
            else -> if (digits.length > 10) "+$digits" else digits
        }
    }

    /** Same subscriber: compares the last 10 digits. */
    fun sameNumber(a: String?, b: String?): Boolean {
        val x = a?.filter { it.isDigit() }?.takeLast(10) ?: return false
        val y = b?.filter { it.isDigit() }?.takeLast(10) ?: return false
        return x.length >= 6 && x == y
    }

    // ------------------------------------------------------------ call log
    /** android.provider.CallLog.Calls TYPE_* → API direction. */
    fun direction(type: Int): String? = when (type) {
        1 -> "incoming"           // INCOMING_TYPE
        2 -> "outgoing"           // OUTGOING_TYPE
        3 -> "missed"             // MISSED_TYPE
        4 -> "incoming"           // VOICEMAIL_TYPE (treated as incoming)
        5 -> "rejected"           // REJECTED_TYPE
        6 -> "blocked"            // BLOCKED_TYPE
        7 -> "incoming"           // ANSWERED_EXTERNALLY_TYPE
        else -> null
    }

    /** Stable id per call-log row: the row _ID plus the call's start (rows can be re-numbered by some OEM restores). */
    fun deviceCallId(rowId: Long, dateMillis: Long): String = "$rowId-${dateMillis / 1000}"

    /**
     * Is a call-log row on the work SIM? OEMs store PHONE_ACCOUNT_ID as the subscription id ("2"),
     * the ICCID (sometimes with a trailing "F"), or the slot index. [workIds] holds every known form
     * of the work SIM's account (resolved via TelecomManager when possible).
     */
    fun isWorkSim(accountId: String?, workIds: Set<String>, workSubId: Int?, workSlot: Int?, iccIdKnown: Boolean): Boolean {
        if (accountId.isNullOrBlank()) return false
        val a = accountId.trim().uppercase().removeSuffix("F")
        if (workIds.any { it.trim().uppercase().removeSuffix("F") == a }) return true
        if (workSubId != null && a == workSubId.toString()) return true
        // slot index form only when the account id is clearly not a subscription id or ICCID
        if (!iccIdKnown && workSlot != null && a.length == 1 && a == workSlot.toString() && workSubId == null) return true
        return false
    }

    // ------------------------------------------------------------ working hours
    private val days = mapOf(DayOfWeek.MONDAY to "mon", DayOfWeek.TUESDAY to "tue", DayOfWeek.WEDNESDAY to "wed",
        DayOfWeek.THURSDAY to "thu", DayOfWeek.FRIDAY to "fri", DayOfWeek.SATURDAY to "sat", DayOfWeek.SUNDAY to "sun")

    fun inWorkingHours(atMillis: Long, hours: Map<String, DayHours>, tz: String, graceMinutes: Long = 0): Boolean {
        if (hours.isEmpty()) return true
        val zone = runCatching { ZoneId.of(tz) }.getOrDefault(ZoneId.of("Asia/Kolkata"))
        val t = LocalDateTime.ofInstant(Instant.ofEpochMilli(atMillis), zone)
        val h = hours[days[t.dayOfWeek]] ?: return false
        if (h.off) return false
        val start = runCatching { LocalTime.parse(h.start) }.getOrDefault(LocalTime.of(9, 30)).minusMinutes(graceMinutes)
        val end = runCatching { LocalTime.parse(h.end) }.getOrDefault(LocalTime.of(18, 30)).plusMinutes(graceMinutes)
        val now = t.toLocalTime()
        return !now.isBefore(start) && !now.isAfter(end)
    }

    // ------------------------------------------------------------ recordings
    val AUDIO_EXT = setOf("m4a", "aac", "amr", "mp3", "wav", "3gp", "opus", "ogg", "awb")

    /** Built-in recording folders per brand (relative to external storage); config paths come first. */
    val DEFAULT_FOLDERS = listOf(
        "Recordings/Call", "Call", "Recordings/Call Recordings", "Music/Recordings/Call Recordings",
        "MIUI/sound_recorder/call_rec", "Recordings/Record/Call", "Record/Call", "Sounds/CallRecord",
        "CallRecordings", "Recordings", "Music/Recordings", "PhoneRecord", "Record/PhoneRecord",
    )

    data class FileMeta(val number: String?, val timestamp: Long?)

    private val tsFormats = listOf("yyyyMMddHHmmss", "yyyyMMdd_HHmmss", "yyyyMMdd-HHmmss", "yyyy-MM-dd HH-mm-ss",
        "yyyy-MM-dd_HH-mm-ss", "yyyy-MM-dd-HH-mm-ss", "yyMMdd_HHmmss", "yyMMddHHmmss", "dd-MM-yyyy HH-mm-ss")
        .map { DateTimeFormatter.ofPattern(it) }

    /** Python-style named groups from the backend ((?P<x>…)) work in Java as (?<x>…). */
    fun javaPattern(py: String): Regex? = runCatching { Regex(py.replace("(?P<", "(?<"), RegexOption.IGNORE_CASE) }.getOrNull()

    fun parseTimestamp(raw: String, zone: ZoneId): Long? {
        val s = raw.trim()
        for (f in tsFormats) {
            val dt = runCatching { LocalDateTime.parse(s, f) }.getOrNull() ?: continue
            return dt.atZone(zone).toInstant().toEpochMilli()
        }
        return null
    }

    /** Number and time from a dialer file name, using the config's patterns then generic fallbacks. */
    fun parseFileName(name: String, patterns: List<String>, zone: ZoneId): FileMeta {
        for (p in patterns) {
            val m = javaPattern(p)?.find(name) ?: continue
            val num = runCatching { m.groups["number"]?.value }.getOrNull()
            val ts = runCatching { m.groups["ts"]?.value }.getOrNull()?.let { parseTimestamp(it, zone) }
            if (num != null || ts != null) return FileMeta(num?.let(::normalizeNumber), ts)
        }
        return parseTokens(name.substringBeforeLast('.'), zone)
    }

    /** Generic fallback: split on separators, then find a date-time (single or paired tokens) and a phone number token. */
    private fun parseTokens(base: String, zone: ZoneId): FileMeta {
        val t = base.split(Regex("[_\\s()\\[\\]]+")).filter { it.isNotBlank() }
        var ts: Long? = null
        val used = mutableSetOf<Int>()
        for (i in t.indices) {
            val a = t[i]; val b = t.getOrNull(i + 1)
            val single = when {
                Regex("\\d{14}").matches(a) -> a
                Regex("\\d{8}-\\d{6}").matches(a) -> a
                else -> null
            }
            if (single != null) { ts = parseTimestamp(single, zone); if (ts != null) { used += i; break } }
            if (b != null) {
                val pair = when {
                    Regex("\\d{8}").matches(a) && Regex("\\d{6}").matches(b) -> "${a}_$b"
                    Regex("\\d{6}").matches(a) && Regex("\\d{6}").matches(b) -> "${a}_$b"
                    Regex("\\d{4}-\\d{2}-\\d{2}").matches(a) && Regex("\\d{2}-\\d{2}-\\d{2}").matches(b) -> "$a $b"
                    Regex("\\d{2}-\\d{2}-\\d{4}").matches(a) && Regex("\\d{2}-\\d{2}-\\d{2}").matches(b) -> "$a $b"
                    else -> null
                }
                if (pair != null) { ts = parseTimestamp(pair, zone); if (ts != null) { used += i; used += i + 1; break } }
            }
        }
        val num = t.withIndex().firstOrNull { (i, s) -> i !in used && Regex("\\+?\\d{10,13}").matches(s.replace("-", "")) }
            ?.value?.replace("-", "")?.let(::normalizeNumber)
        return FileMeta(num, ts)
    }

    data class CallRef(val deviceCallId: String, val number: String, val startedAt: Long, val duration: Int)

    /**
     * Section 8.2: same number (when the file has one) and file time within ±90 s of the call's
     * start or end; among several candidates the closest duration wins (else the closest time).
     */
    fun match(fileTime: Long, fileNumber: String?, fileDuration: Int?, calls: List<CallRef>, windowMs: Long = 90_000): CallRef? {
        val c = calls.filter { call ->
            val end = call.startedAt + call.duration * 1000L
            val timeOk = abs(fileTime - call.startedAt) <= windowMs || abs(fileTime - end) <= windowMs
            val numberOk = fileNumber == null || sameNumber(fileNumber, call.number)
            timeOk && numberOk && call.duration > 0
        }
        if (c.isEmpty()) return null
        return if (fileDuration != null && fileDuration > 0) {
            c.minWith(compareBy({ abs(it.duration - fileDuration) }, { timeDistance(fileTime, it) }))
        } else c.minBy { timeDistance(fileTime, it) }
    }

    private fun timeDistance(t: Long, c: CallRef): Long =
        minOf(abs(t - c.startedAt), abs(t - (c.startedAt + c.duration * 1000L)))

    /** A file that matched nothing but sits near a work call is reported (metadata only); otherwise it is personal and ignored. */
    fun nearWorkCall(fileTime: Long, calls: List<CallRef>, windowMs: Long = 10 * 60_000): Boolean =
        calls.any { abs(fileTime - it.startedAt) <= windowMs || abs(fileTime - (it.startedAt + it.duration * 1000L)) <= windowMs }

    fun mimeFor(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase()) {
        "m4a", "aac" -> "audio/mp4"
        "amr", "awb" -> "audio/amr"
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "3gp" -> "audio/3gpp"
        "opus", "ogg" -> "audio/ogg"
        else -> "application/octet-stream"
    }

    /** Recordings retry schedule from the API doc: 1, 5, 15, 60 minutes, then hourly. */
    fun recordingBackoffMs(attempts: Int): Long = longArrayOf(60_000, 5 * 60_000, 15 * 60_000, 60 * 60_000)
        .let { it[minOf(attempts, it.size - 1)] }

    /** Work-SIM rows previously seen but no longer in the call log (deleted by the user). */
    fun deletedIds(trackedRowIds: Map<String, Long>, presentRowIds: Set<Long>): List<String> =
        trackedRowIds.filter { (_, row) -> row !in presentRowIds }.keys.toList()
}
