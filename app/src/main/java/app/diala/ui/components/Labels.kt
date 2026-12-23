package app.diala.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.diala.R

/**
 * Human label for a server code (call direction, follow-up type/status, visit outcome).
 * Unknown codes are shown as plain words ("site_visit" -> "Site visit"), never raw.
 */
@Composable
fun codeLabel(code: String?): String? {
    val res = when (code) {
        null, "" -> return null
        "outgoing" -> R.string.dir_outgoing
        "incoming" -> R.string.dir_incoming
        "missed" -> R.string.dir_missed
        "rejected" -> R.string.dir_rejected
        "blocked" -> R.string.dir_blocked
        "call" -> R.string.ft_call
        "whatsapp" -> R.string.ft_whatsapp
        "site_visit" -> R.string.ft_visit
        "due" -> R.string.fs_due
        "overdue" -> R.string.fs_overdue
        "done_on_time" -> R.string.fs_done_on_time
        "done_late" -> R.string.fs_done_late
        "cancelled" -> R.string.fs_cancelled
        "scheduled" -> R.string.vs_scheduled
        "interested" -> R.string.vo_interested
        "not_interested" -> R.string.vo_not_interested
        "negotiation" -> R.string.vo_negotiation
        "booked" -> R.string.vo_booked
        "no_show" -> R.string.vo_no_show
        "reschedule" -> R.string.vo_reschedule
        else -> return humanize(code)
    }
    return stringResource(res)
}

/** "assigned:incoming_call" -> "Assigned incoming call". */
fun humanize(code: String): String =
    code.replace('_', ' ').replace(':', ' ').trim().replaceFirstChar { it.uppercase() }
