package app.diala.tracking

import kotlinx.coroutines.tasks.await
import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.provider.CallLog
import android.provider.Settings as SysSettings
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat

/** One active SIM as Android reports it. */
data class Sim(
    val subId: Int,
    val slot: Int,
    val carrier: String,
    val number: String?,
    val accountIds: Set<String>,
    val iccKnown: Boolean,
)

/** A raw call-log row (before the work-SIM filter). */
data class CallRow(val rowId: Long, val number: String?, val type: Int, val date: Long, val duration: Int, val accountId: String?)

/** Thin wrappers over Android APIs used by the tracker and the setup wizard. */
object Phone {
    /**
     * One location fix for a check-in (never tracked otherwise). Tries Google's fused provider, then
     * Android's own LocationManager (phones without Google Play services), then a recent last-known
     * fix. Returns null if nothing arrives within ~30 s.
     */
    @android.annotation.SuppressLint("MissingPermission")
    suspend fun currentLocation(ctx: Context): android.location.Location? {
        if (!has(ctx, Manifest.permission.ACCESS_FINE_LOCATION) && !has(ctx, Manifest.permission.ACCESS_COARSE_LOCATION)) return null
        val fused: android.location.Location? = kotlinx.coroutines.withTimeoutOrNull(12_000L) {
            runCatching {
                com.google.android.gms.location.LocationServices.getFusedLocationProviderClient(ctx)
                    .getCurrentLocation(com.google.android.gms.location.Priority.PRIORITY_HIGH_ACCURACY, null)
                    .await()
            }.getOrNull()
        }
        if (fused != null) return fused
        val lm = ctx.getSystemService(android.location.LocationManager::class.java) ?: return null
        val providers = listOf(android.location.LocationManager.GPS_PROVIDER, android.location.LocationManager.NETWORK_PROVIDER)
            .filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        for (provider in providers) {
            val fix = kotlinx.coroutines.withTimeoutOrNull(15_000) {
                kotlinx.coroutines.suspendCancellableCoroutine<android.location.Location?> { cont ->
                    if (Build.VERSION.SDK_INT >= 30) {
                        val signal = android.os.CancellationSignal()
                        cont.invokeOnCancellation { signal.cancel() }
                        lm.getCurrentLocation(provider, signal, ctx.mainExecutor) { if (cont.isActive) cont.resumeWith(Result.success(it)) }
                    } else {
                        val listener = object : android.location.LocationListener {
                            override fun onLocationChanged(l: android.location.Location) { if (cont.isActive) cont.resumeWith(Result.success(l)) }
                            @Deprecated("Deprecated in Java") override fun onStatusChanged(p: String?, s: Int, e: android.os.Bundle?) {}
                            override fun onProviderEnabled(p: String) {}
                            override fun onProviderDisabled(p: String) {}
                        }
                        cont.invokeOnCancellation { lm.removeUpdates(listener) }
                        @Suppress("DEPRECATION")
                        lm.requestSingleUpdate(provider, listener, android.os.Looper.getMainLooper())
                    }
                }
            }
            if (fix != null) return fix
        }
        return providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .filter { System.currentTimeMillis() - it.time < 10 * 60_000 }
            .maxByOrNull { it.time }
    }

    fun has(ctx: Context, p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED

    fun storageOk(ctx: Context): Boolean = (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) ||
        (if (Build.VERSION.SDK_INT >= 33) has(ctx, Manifest.permission.READ_MEDIA_AUDIO) else has(ctx, Manifest.permission.READ_EXTERNAL_STORAGE))

    fun notificationsOk(ctx: Context): Boolean = if (Build.VERSION.SDK_INT >= 33)
        has(ctx, Manifest.permission.POST_NOTIFICATIONS) else ctx.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    fun permissions(ctx: Context): Map<String, Boolean> = mapOf(
        "call_log" to has(ctx, Manifest.permission.READ_CALL_LOG),
        "phone_state" to has(ctx, Manifest.permission.READ_PHONE_STATE),
        "phone_numbers" to has(ctx, Manifest.permission.READ_PHONE_NUMBERS),
        "call_phone" to has(ctx, Manifest.permission.CALL_PHONE),
        "storage" to storageOk(ctx),
        "notifications" to notificationsOk(ctx),
        "location" to has(ctx, Manifest.permission.ACCESS_FINE_LOCATION),
        "camera" to has(ctx, Manifest.permission.CAMERA),
        "contacts" to false, // Diala never reads contacts
    )

    fun batteryOptimisationOff(ctx: Context): Boolean =
        ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

    fun batteryPct(ctx: Context): Int? = ctx.getSystemService(BatteryManager::class.java)
        ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }

    fun freeStorageMb(): Int = runCatching {
        val s = StatFs(Environment.getExternalStorageDirectory().path)
        (s.availableBytes / (1024 * 1024)).toInt()
    }.getOrDefault(0)

    fun autoTime(ctx: Context): Boolean = runCatching {
        SysSettings.Global.getInt(ctx.contentResolver, SysSettings.Global.AUTO_TIME) == 1 &&
            SysSettings.Global.getInt(ctx.contentResolver, SysSettings.Global.AUTO_TIME_ZONE) == 1
    }.getOrDefault(true)

    fun network(ctx: Context): String {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "none"
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile"
            else -> "unknown"
        }
    }

    @SuppressLint("MissingPermission", "HardwareIds")
    fun sims(ctx: Context): List<Sim> {
        if (!has(ctx, Manifest.permission.READ_PHONE_STATE)) return emptyList()
        val sm = ctx.getSystemService(SubscriptionManager::class.java) ?: return emptyList()
        val subs = runCatching { sm.activeSubscriptionInfoList }.getOrNull().orEmpty()
        val handleIds = accountHandleIds(ctx)
        return subs.map { info ->
            val number = runCatching {
                if (Build.VERSION.SDK_INT >= 33 && has(ctx, Manifest.permission.READ_PHONE_NUMBERS)) sm.getPhoneNumber(info.subscriptionId)
                else @Suppress("DEPRECATION") info.number
            }.getOrNull()?.takeIf { it.isNotBlank() }
            val icc = runCatching { info.iccId }.getOrNull()?.takeIf { it.isNotBlank() }
            val ids = mutableSetOf(info.subscriptionId.toString())
            icc?.let { ids += it }
            ids += handleIds.filterValues { it == info.subscriptionId }.keys
            Sim(info.subscriptionId, info.simSlotIndex, info.carrierName?.toString() ?: info.displayName?.toString() ?: "SIM",
                number, ids, icc != null)
        }.sortedBy { it.slot }
    }

    /** PhoneAccountHandle id → subscription id (Android 11+). These ids are what the call log stores. */
    @SuppressLint("MissingPermission")
    private fun accountHandleIds(ctx: Context): Map<String, Int> {
        if (Build.VERSION.SDK_INT < 30) return emptyMap()
        val tm = ctx.getSystemService(TelecomManager::class.java) ?: return emptyMap()
        val tel = ctx.getSystemService(TelephonyManager::class.java) ?: return emptyMap()
        val handles: List<PhoneAccountHandle> = runCatching { tm.callCapablePhoneAccounts }.getOrNull().orEmpty()
        return handles.mapNotNull { h -> runCatching { h.id to tel.getSubscriptionId(h) }.getOrNull() }
            .filter { it.second != SubscriptionManager.INVALID_SUBSCRIPTION_ID }.toMap()
    }

    /** The PhoneAccountHandle for a subscription, used to place calls on the work SIM. */
    @SuppressLint("MissingPermission")
    fun handleFor(ctx: Context, subId: Int): PhoneAccountHandle? {
        val tm = ctx.getSystemService(TelecomManager::class.java) ?: return null
        val handles = runCatching { tm.callCapablePhoneAccounts }.getOrNull().orEmpty()
        if (Build.VERSION.SDK_INT >= 30) {
            val tel = ctx.getSystemService(TelephonyManager::class.java)
            handles.firstOrNull { runCatching { tel.getSubscriptionId(it) }.getOrNull() == subId }?.let { return it }
        }
        return handles.firstOrNull { it.id == subId.toString() }
    }

    /** Opens the dialer on the work SIM (ACTION_CALL with the work PhoneAccountHandle). */
    @SuppressLint("MissingPermission")
    fun callIntent(ctx: Context, number: String, workSubId: Int?): Intent {
        val i = Intent(if (has(ctx, Manifest.permission.CALL_PHONE)) Intent.ACTION_CALL else Intent.ACTION_DIAL,
            Uri.fromParts("tel", number, null))
        workSubId?.let { handleFor(ctx, it) }?.let { i.putExtra(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, it) }
        return i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Call-log rows newer than the cursor, plus rows from the last 24 h (they can change after the call). */
    fun readCallLog(ctx: Context, afterRowId: Long, since: Long): List<CallRow> {
        if (!has(ctx, Manifest.permission.READ_CALL_LOG)) return emptyList()
        val out = mutableListOf<CallRow>()
        val proj = arrayOf(CallLog.Calls._ID, CallLog.Calls.NUMBER, CallLog.Calls.TYPE, CallLog.Calls.DATE,
            CallLog.Calls.DURATION, CallLog.Calls.PHONE_ACCOUNT_ID)
        ctx.contentResolver.query(CallLog.Calls.CONTENT_URI, proj, "${CallLog.Calls._ID} > ? OR ${CallLog.Calls.DATE} > ?",
            arrayOf(afterRowId.toString(), since.toString()), "${CallLog.Calls._ID} ASC")?.use { c ->
            while (c.moveToNext()) {
                out += CallRow(c.getLong(0), c.getString(1), c.getInt(2), c.getLong(3), c.getInt(4), c.getString(5))
            }
        }
        return out
    }

    /** All call-log row ids since [since] (for detecting deleted work-SIM rows). */
    fun callLogIdsSince(ctx: Context, since: Long): Set<Long> {
        if (!has(ctx, Manifest.permission.READ_CALL_LOG)) return emptySet()
        val ids = HashSet<Long>()
        ctx.contentResolver.query(CallLog.Calls.CONTENT_URI, arrayOf(CallLog.Calls._ID), "${CallLog.Calls.DATE} > ?",
            arrayOf(since.toString()), null)?.use { c -> while (c.moveToNext()) ids += c.getLong(0) }
        return ids
    }
}
