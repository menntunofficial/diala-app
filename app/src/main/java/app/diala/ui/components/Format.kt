package app.diala.ui.components

import java.text.NumberFormat
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Indian formats: ₹, lakh, crore; local times. Pure functions (unit-tested). */
object Fmt {
    private val india = Locale.forLanguageTag("en-IN")

    fun money(v: Double?): String {
        if (v == null) return "—"
        return when {
            v >= 1_00_00_000 -> "₹" + trim(v / 1_00_00_000) + " Cr"
            v >= 1_00_000 -> "₹" + trim(v / 1_00_000) + " L"
            else -> "₹" + NumberFormat.getNumberInstance(india).format(v.toLong())
        }
    }

    fun budget(min: Double?, max: Double?): String? = when {
        min == null && max == null -> null
        min != null && max != null && min != max -> "${money(min)}–${money(max).removePrefix("₹")}"
        else -> money(max ?: min)
    }

    private fun trim(d: Double): String = if (d % 1.0 == 0.0) d.toLong().toString() else String.format(Locale.US, "%.2f", d).trimEnd('0').trimEnd('.')

    fun parse(iso: String?): ZonedDateTime? = iso?.let {
        runCatching { OffsetDateTime.parse(it).atZoneSameInstant(ZoneId.systemDefault()) }.getOrNull()
            ?: runCatching { LocalDate.parse(it).atStartOfDay(ZoneId.systemDefault()) }.getOrNull()
    }

    fun time(iso: String?): String = parse(iso)?.format(DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())) ?: ""
    fun dateTime(iso: String?): String = parse(iso)?.format(DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.getDefault())) ?: ""
    fun date(iso: String?): String = parse(iso)?.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())) ?: ""

    /** "2 days ago" style text in English or Hindi. */
    fun ago(iso: String?, hindi: Boolean, now: Instant = Instant.now()): String? {
        val t = parse(iso)?.toInstant() ?: return null
        val d = Duration.between(t, now)
        val m = d.toMinutes()
        return when {
            m < 1 -> if (hindi) "अभी" else "just now"
            m < 60 -> if (hindi) "$m मिनट पहले" else "$m min ago"
            m < 24 * 60 -> (m / 60).let { if (hindi) "$it घंटे पहले" else "$it h ago" }
            else -> (m / (24 * 60)).let { if (hindi) "$it दिन पहले" else if (it == 1L) "1 day ago" else "$it days ago" }
        }
    }

    fun talk(seconds: Int): String = when {
        seconds < 60 -> "${seconds}s"
        seconds < 3600 -> "${seconds / 60}m"
        else -> "${seconds / 3600}h ${(seconds % 3600) / 60}m"
    }

    fun isoAt(dt: ZonedDateTime): String = dt.toOffsetDateTime().toString()
}
