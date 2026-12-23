package app.diala.tracking

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

/** Brand-specific screens: autostart / background, battery, the dialer's call-recording setting. */
object Oem {
    val brand: String get() = Build.MANUFACTURER.lowercase()

    private fun component(pkg: String, cls: String) = Intent().setComponent(ComponentName(pkg, cls))

    fun autostartIntents(ctx: Context): List<Intent> {
        val list = when {
            brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco") -> listOf(
                component("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"))
            brand.contains("oppo") || brand.contains("realme") || brand.contains("oneplus") -> listOf(
                component("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                component("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
                component("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
                component("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity"))
            brand.contains("vivo") || brand.contains("iqoo") -> listOf(
                component("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
                component("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
                component("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"))
            brand.contains("samsung") -> listOf(
                component("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"),
                component("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity"))
            else -> emptyList()
        }
        return (list + appDetails(ctx)).map { it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    }

    fun appDetails(ctx: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))

    fun batteryIntent(ctx: Context): Intent =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))

    fun allFilesIntent(ctx: Context): Intent =
        Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${ctx.packageName}"))

    fun dateTimeIntent(): Intent = Intent(Settings.ACTION_DATE_SETTINGS)

    /** Opens the phone's dialer (its settings hold "Record calls"). */
    fun dialerIntents(): List<Intent> = listOf(
        component("com.samsung.android.dialer", "com.samsung.android.dialer.DialtactsActivity"),
        component("com.android.contacts", "com.android.contacts.activities.TwelveKeyDialer"),
        Intent(Intent.ACTION_DIAL),
    ).map { it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }

    /** Steps shown next to the "Dialer auto-recording" row (English; Hindi in strings via key). */
    fun recordingHintKey(): String = when {
        brand.contains("samsung") -> "samsung"
        brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco") -> "xiaomi"
        brand.contains("oppo") || brand.contains("realme") || brand.contains("oneplus") -> "oppo"
        brand.contains("vivo") || brand.contains("iqoo") -> "vivo"
        else -> "generic"
    }

    /** Google's Phone app keeps recordings private: Diala can track calls but not recordings there. */
    fun usesPrivateDialer(ctx: Context): Boolean = runCatching {
        val tm = ctx.getSystemService(android.telecom.TelecomManager::class.java)
        tm.defaultDialerPackage == "com.google.android.dialer"
    }.getOrDefault(false)

    fun startFirst(ctx: Context, intents: List<Intent>): Boolean {
        for (i in intents) if (runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true }.getOrDefault(false)) return true
        return false
    }
}
