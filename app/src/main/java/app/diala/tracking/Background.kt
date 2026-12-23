package app.diala.tracking

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.os.Build
import android.os.FileObserver
import android.os.Handler
import android.os.Looper
import android.provider.CallLog
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.diala.data.local.Settings
import app.diala.data.repo.ConfigRepo
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject

object Work {
    private const val PERIODIC = "diala-periodic"
    private const val NOW = "diala-now"

    /** 15-minute backstop: call log, recordings, outbox, heartbeat; survives Doze and reboots. */
    fun schedule(ctx: Context) {
        val req = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.NOT_REQUIRED).build())
            .build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    /** Run a cycle as soon as the network allows (after a call, on app open, "Sync now"). */
    fun now(ctx: Context, heartbeat: Boolean = false) {
        val req = OneTimeWorkRequestBuilder<SyncWorker>()
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(androidx.work.workDataOf("heartbeat" to heartbeat))
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, req)
    }

    fun cancelAll(ctx: Context) = WorkManager.getInstance(ctx).cancelAllWork()
}

@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted ctx: Context,
    @Assisted params: WorkerParameters,
    private val engine: TrackingEngine,
    private val configRepo: ConfigRepo,
) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        engine.runCycle(heartbeat = inputData.getBoolean("heartbeat", false), reason = "worker")
        TrackingService.ensure(applicationContext, engine, configRepo)
        return Result.success()
    }

    override suspend fun getForegroundInfo(): androidx.work.ForegroundInfo {
        val n = Notifier(applicationContext).tracking()
        return if (Build.VERSION.SDK_INT >= 34)
            androidx.work.ForegroundInfo(Notifier.ID_TRACKING + 10, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else androidx.work.ForegroundInfo(Notifier.ID_TRACKING + 10, n)
    }
}

/** Restart tracking after reboot and after an app update (queues survive both). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        Work.schedule(ctx)
        Work.now(ctx, heartbeat = true)
    }
}

/**
 * Foreground service during working hours ("Diala is tracking work calls"): watches the call
 * log and the recording folders while the process is alive, and reacts when a call ends.
 */
@AndroidEntryPoint
class TrackingService : LifecycleService() {
    @Inject lateinit var engine: TrackingEngine
    @Inject lateinit var notifier: Notifier
    @Inject lateinit var configRepo: ConfigRepo
    @Inject lateinit var settings: Settings

    private val main = Handler(Looper.getMainLooper())
    private var debounce: Job? = null
    private val fileObservers = mutableListOf<FileObserver>()
    private var telephonyCallback: Any? = null
    private var wasInCall = false

    companion object {
        fun start(ctx: Context) = runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, TrackingService::class.java)) }
        fun stop(ctx: Context) = ctx.stopService(Intent(ctx, TrackingService::class.java))

        /** Run the service in working hours only; outside them WorkManager alone keeps tracking. */
        suspend fun ensure(ctx: Context, engine: TrackingEngine, configRepo: ConfigRepo) {
            if (!engine.trackingActive()) { stop(ctx); return }
            val cfg = runCatching { configRepo.current() }.getOrNull() ?: return
            val inHours = Logic.inWorkingHours(System.currentTimeMillis(), cfg.workingHours, cfg.timezone, graceMinutes = 30)
            if (inHours) start(ctx) else stop(ctx)
        }
    }

    private val callLogObserver = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) = schedule(3_000, "calllog")
    }

    override fun onCreate() {
        super.onCreate()
        notifier.createChannels()
        val n = notifier.tracking()
        if (Build.VERSION.SDK_INT >= 34) startForeground(Notifier.ID_TRACKING, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(Notifier.ID_TRACKING, n)
        runCatching { contentResolver.registerContentObserver(CallLog.Calls.CONTENT_URI, true, callLogObserver) }
        watchCallState()
        lifecycleScope.launch { watchFolders() }
        schedule(1_000, "service-start")
    }

    private fun schedule(delayMs: Long, reason: String) {
        debounce?.cancel()
        debounce = lifecycleScope.launch { delay(delayMs); engine.runCycle(reason = reason) }
    }

    private suspend fun watchFolders() {
        fileObservers.forEach { it.stopWatching() }; fileObservers.clear()
        for (dir in engine.recordingFolders(runCatching { configRepo.current() }.getOrNull())) {
            val o = object : FileObserver(File(dir.absolutePath), CLOSE_WRITE or MOVED_TO) {
                override fun onEvent(event: Int, path: String?) { main.post { schedule(50_000, "recording") } }
            }
            o.startWatching(); fileObservers += o
        }
    }

    private fun onIdleAfterCall() {
        lifecycleScope.launch {
            delay(3_000)
            val visible = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            engine.onCallEnded(visible)
            delay(60_000) // the dialer finishes writing the recording
            engine.runCycle(reason = "after-call-recording")
        }
    }

    private fun onState(state: Int) {
        if (state == TelephonyManager.CALL_STATE_IDLE && wasInCall) { wasInCall = false; onIdleAfterCall() }
        else if (state != TelephonyManager.CALL_STATE_IDLE) wasInCall = true
    }

    @Suppress("DEPRECATION")
    private fun watchCallState() {
        if (!Phone.has(this, android.Manifest.permission.READ_PHONE_STATE)) return
        val tm = getSystemService(TelephonyManager::class.java)
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                val cb = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                    override fun onCallStateChanged(state: Int) = onState(state)
                }
                tm.registerTelephonyCallback(mainExecutor, cb); telephonyCallback = cb
            } else {
                val l = object : PhoneStateListener() {
                    override fun onCallStateChanged(state: Int, phoneNumber: String?) = onState(state)
                }
                tm.listen(l, PhoneStateListener.LISTEN_CALL_STATE); telephonyCallback = l
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onDestroy() {
        runCatching { contentResolver.unregisterContentObserver(callLogObserver) }
        fileObservers.forEach { it.stopWatching() }
        val tm = getSystemService(TelephonyManager::class.java)
        val cb = telephonyCallback
        if (cb != null) runCatching {
            if (Build.VERSION.SDK_INT >= 31) tm.unregisterTelephonyCallback(cb as TelephonyCallback)
            else tm.listen(cb as PhoneStateListener, PhoneStateListener.LISTEN_NONE)
        }
        super.onDestroy()
    }
}
