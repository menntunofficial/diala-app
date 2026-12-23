package app.diala.tracking

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.diala.R
import app.diala.ui.MainActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Local notifications only (section 9.4). Nothing comes from a server push. */
@Singleton
class Notifier @Inject constructor(@ApplicationContext private val ctx: Context) {
    companion object {
        const val CH_TRACKING = "tracking"
        const val CH_OUTCOME = "outcome"
        const val CH_HEALTH = "health"
        const val ID_TRACKING = 1
        const val ID_STUCK = 2
        const val ID_STOPPED = 3
        const val EXTRA_OUTCOME_CALL = "outcome_call_id"
        const val EXTRA_OPEN = "open"
    }

    private val nm = ctx.getSystemService(NotificationManager::class.java)

    fun createChannels() {
        nm.createNotificationChannels(listOf(
            NotificationChannel(CH_TRACKING, ctx.getString(R.string.ch_tracking), NotificationManager.IMPORTANCE_MIN)
                .apply { setShowBadge(false) },
            NotificationChannel(CH_OUTCOME, ctx.getString(R.string.ch_outcome), NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(CH_HEALTH, ctx.getString(R.string.ch_health), NotificationManager.IMPORTANCE_HIGH),
        ))
    }

    private fun open(extra: String? = null, value: String? = null, req: Int = 0): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (extra != null) i.putExtra(extra, value)
        return PendingIntent.getActivity(ctx, req, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun tracking(): Notification = NotificationCompat.Builder(ctx, CH_TRACKING)
        .setSmallIcon(R.drawable.ic_stat_diala)
        .setContentTitle(ctx.getString(R.string.notif_tracking))
        .setContentText(ctx.getString(R.string.notif_tracking_text))
        .setOngoing(true).setSilent(true)
        .setPriority(NotificationCompat.PRIORITY_MIN)
        .setContentIntent(open(EXTRA_OPEN, "tracking"))
        .build()

    fun logOutcome(callId: String, who: String) {
        val n = NotificationCompat.Builder(ctx, CH_OUTCOME)
            .setSmallIcon(R.drawable.ic_stat_diala)
            .setContentTitle(ctx.getString(R.string.notif_outcome, who))
            .setContentText(ctx.getString(R.string.notif_outcome_text))
            .setAutoCancel(true)
            .setContentIntent(open(EXTRA_OUTCOME_CALL, callId, callId.hashCode()))
            .build()
        runCatching { nm.notify(callId.hashCode(), n) }
    }

    fun cancelOutcome(callId: String) = nm.cancel(callId.hashCode())

    fun recordingsStuck(count: Int) {
        val n = NotificationCompat.Builder(ctx, CH_HEALTH)
            .setSmallIcon(R.drawable.ic_stat_diala)
            .setContentTitle(ctx.resources.getQuantityString(R.plurals.notif_stuck, count, count))
            .setContentText(ctx.getString(R.string.notif_stuck_text))
            .setAutoCancel(true).setContentIntent(open(EXTRA_OPEN, "health", 2)).build()
        runCatching { nm.notify(ID_STUCK, n) }
    }

    fun clearStuck() = nm.cancel(ID_STUCK)

    fun trackingStopped(reason: String) {
        val n = NotificationCompat.Builder(ctx, CH_HEALTH)
            .setSmallIcon(R.drawable.ic_stat_diala)
            .setContentTitle(ctx.getString(R.string.notif_stopped))
            .setContentText(reason)
            .setStyle(NotificationCompat.BigTextStyle().bigText(reason))
            .setAutoCancel(true).setContentIntent(open(EXTRA_OPEN, "health", 3)).build()
        runCatching { nm.notify(ID_STOPPED, n) }
    }

    fun clearStopped() = nm.cancel(ID_STOPPED)
}
