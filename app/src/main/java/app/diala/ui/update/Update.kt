package app.diala.ui.update

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.diala.R
import app.diala.data.net.DialaApi
import app.diala.data.net.VersionCheck
import app.diala.data.net.api
import app.diala.ui.onboarding.OnboardingPage
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject

/** Section 10: download the APK with DownloadManager, check size/hash, open the installer. Queues survive (Room is untouched). */
@HiltViewModel
class UpdateVm @Inject constructor(@ApplicationContext private val ctx: Context, private val api: DialaApi) : ViewModel() {
    val progress = MutableStateFlow<Float?>(null)
    val error = MutableStateFlow<String?>(null)

    fun canInstall() = ctx.packageManager.canRequestPackageInstalls()

    fun allowInstalls() = runCatching {
        ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun download(initial: VersionCheck) = viewModelScope.launch {
        error.value = null; progress.value = 0f
        try {
            val v = api { api.versionCheck() }.takeIf { it.apkUrl != null } ?: initial // fresh 15-minute URL
            val url = v.apkUrl ?: error("no APK URL")
            val dir = ctx.getExternalFilesDir("updates")!!.apply { mkdirs(); listFiles()?.forEach { it.delete() } }
            val file = File(dir, "diala-${v.latestVersionCode}.apk")
            val dm = ctx.getSystemService(DownloadManager::class.java)
            val id = dm.enqueue(DownloadManager.Request(Uri.parse(url)).setTitle("Diala ${v.latestVersionName ?: ""}")
                .setDestinationUri(Uri.fromFile(file)).setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE))
            while (true) {
                val (status, done, total) = dm.query(DownloadManager.Query().setFilterById(id)).use { c ->
                    if (!c.moveToFirst()) Triple(DownloadManager.STATUS_FAILED, 0L, 0L)
                    else Triple(c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                        c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                        c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)))
                }
                if (total > 0) progress.value = done.toFloat() / total
                if (status == DownloadManager.STATUS_SUCCESSFUL) break
                if (status == DownloadManager.STATUS_FAILED) error("download failed")
                delay(500)
            }
            v.apkSizeBytes?.let { if (file.length() != it) error("size mismatch") }
            v.apkSha256?.let { want -> if (sha256(file) != want.lowercase()) error("checksum mismatch") }
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
            ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
            progress.value = null
        } catch (e: Exception) { error.value = e.message; progress.value = null }
    }

    private suspend fun sha256(f: File): String = withContext(Dispatchers.IO) {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s -> val b = ByteArray(64 * 1024); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }
        md.digest().joinToString("") { "%02x".format(it) }
    }
}

@Composable
fun UpdateScreen(info: VersionCheck, blocking: Boolean, onLater: () -> Unit, vm: UpdateVm = hiltViewModel()) {
    val p by vm.progress.collectAsState()
    val err by vm.error.collectAsState()
    OnboardingPage(stringResource(if (blocking) R.string.update_required else R.string.update_available, info.latestVersionName ?: ""),
        { Text(info.notes ?: stringResource(R.string.update_text)) }) {
        if (!vm.canInstall()) {
            Text(stringResource(R.string.allow_installs_text), style = MaterialTheme.typography.bodyMedium)
            OutlinedButton({ vm.allowInstalls() }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.allow_installs)) }
            Spacer(Modifier.height(8.dp))
        }
        p?.let { LinearProgressIndicator(progress = { it }, Modifier.fillMaxWidth()); Spacer(Modifier.height(8.dp)) }
        err?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button({ vm.download(info) }, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = p == null) { Text(stringResource(R.string.download_update)) }
        Text(stringResource(R.string.update_keeps_queue), style = MaterialTheme.typography.bodyMedium)
        if (!blocking) OutlinedButton(onLater, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.later)) }
    }
}
