package app.diala.ui.visits

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.diala.R
import app.diala.data.net.BookingIn
import app.diala.data.net.FollowupIn
import app.diala.data.net.SiteVisitIn
import app.diala.data.net.VisitOutcomeIn
import app.diala.data.repo.Actions
import app.diala.data.repo.ConfigRepo
import app.diala.data.repo.SubmitResult
import app.diala.tracking.Phone
import app.diala.ui.components.DateTimeField
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class VisitVm @Inject constructor(private val actions: Actions, val configRepo: ConfigRepo, @ApplicationContext private val ctx: Context) : ViewModel() {
    val busy = MutableStateFlow(false)
    val location = MutableStateFlow<Triple<Double, Double, Float>?>(null)
    val photo = MutableStateFlow<File?>(null)
    val checkedIn = MutableStateFlow(false)

    private fun run(block: suspend () -> SubmitResult, done: (SubmitResult) -> Unit) = viewModelScope.launch {
        busy.value = true; try { done(block()) } finally { busy.value = false }
    }

    fun book(body: SiteVisitIn, done: (SubmitResult) -> Unit) = run({ actions.bookVisit(body) }, done)
    fun followup(body: FollowupIn, done: (SubmitResult) -> Unit) = run({ actions.followup(body) }, done)
    fun outcome(id: String, body: VisitOutcomeIn, done: (SubmitResult) -> Unit) = run({ actions.visitOutcome(id, body) }, done)
    fun booking(body: BookingIn, done: (SubmitResult) -> Unit) = run({ actions.booking(body) }, done)
    fun checkin(id: String, done: (SubmitResult) -> Unit) {
        val l = location.value ?: return
        run({ actions.checkin(id, l.first, l.second, photo.value?.absolutePath) }) { r -> if (r !is SubmitResult.Rejected) checkedIn.value = true; done(r) }
    }

    /** Fused location, high accuracy, only at check-in (never tracked otherwise). */
    @SuppressLint("MissingPermission")
    fun locate() = viewModelScope.launch {
        if (!Phone.has(ctx, Manifest.permission.ACCESS_FINE_LOCATION)) return@launch
        runCatching {
            LocationServices.getFusedLocationProviderClient(ctx).getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null).await()
        }.getOrNull()?.let { location.value = Triple(it.latitude, it.longitude, it.accuracy) }
    }

    /** Re-encodes the camera photo as JPEG ≤ 1 MB in app cache (our own copy; deleted after upload). */
    fun compress(src: File) = viewModelScope.launch {
        val out = withContext(Dispatchers.IO) {
            val bmp = BitmapFactory.decodeFile(src.absolutePath, BitmapFactory.Options().apply { inSampleSize = 2 }) ?: return@withContext null
            val dst = File(File(ctx.cacheDir, "photos").apply { mkdirs() }, "visit-${UUID.randomUUID()}.jpg")
            var q = 85
            do {
                FileOutputStream(dst).use { bmp.compress(Bitmap.CompressFormat.JPEG, q, it) }
                q -= 10
            } while (dst.length() > 1_000_000 && q > 20)
            src.delete(); dst
        }
        photo.value = out
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Page(title: String, n: app.diala.ui.main.Nav, content: @Composable () -> Unit) {
    Scaffold(topBar = { TopAppBar(title = { Text(title) },
        navigationIcon = { IconButton({ n.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) } }) }) { pad ->
        Column(Modifier.padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }
}

@Composable
private fun reporter(snack: SnackbarHostState, after: () -> Unit = {}): (SubmitResult) -> Unit {
    val scope = rememberCoroutineScope()
    val saved = stringResource(R.string.saved); val queued = stringResource(R.string.saved_offline)
    return { r -> scope.launch {
        when (r) {
            is SubmitResult.Sent -> { snack.showSnackbar(saved); after() }
            SubmitResult.Queued -> { snack.showSnackbar(queued); after() }
            is SubmitResult.Rejected -> snack.showSnackbar(r.error.message)
        }
    } }
}

@Composable
fun BookVisitScreen(n: app.diala.ui.main.Nav, leadId: String, snack: SnackbarHostState, vm: VisitVm = hiltViewModel()) {
    val cfg by vm.configRepo.config.collectAsState()
    val busy by vm.busy.collectAsState()
    var at by remember { mutableStateOf<String?>(null) }
    var projectId by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf("") }
    var open by remember { mutableStateOf(false) }
    val report = reporter(snack) { n.back() }
    Page(stringResource(R.string.book_visit), n) {
        DateTimeField(stringResource(R.string.visit_time), at, { at = it })
        Box {
            OutlinedButton({ open = true }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                Text(cfg?.projects?.firstOrNull { it.id == projectId }?.name ?: stringResource(R.string.choose_project))
            }
            DropdownMenu(open, { open = false }) { cfg?.projects?.forEach { p -> DropdownMenuItem({ Text(p.name) }, { projectId = p.id; open = false }) } }
        }
        OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.note)) }, minLines = 2)
        Button({ vm.book(SiteVisitIn(leadId, projectId, at!!, note.ifBlank { null }), report) }, Modifier.fillMaxWidth().heightIn(min = 56.dp),
            enabled = at != null && !busy) { Text(stringResource(R.string.book_visit)) }
    }
}

@Composable
fun NewFollowupScreen(n: app.diala.ui.main.Nav, leadId: String, snack: SnackbarHostState, vm: VisitVm = hiltViewModel()) {
    val busy by vm.busy.collectAsState()
    var at by remember { mutableStateOf<String?>(null) }
    var type by remember { mutableStateOf("call") }
    var note by remember { mutableStateOf("") }
    val report = reporter(snack) { n.back() }
    Page(stringResource(R.string.add_followup), n) {
        DateTimeField(stringResource(R.string.next_followup_pick), at, { at = it })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("call" to R.string.ft_call, "site_visit" to R.string.ft_visit).forEach { (k, l) -> FilterChip(type == k, { type = k }, label = { Text(stringResource(l)) }) }
        }
        OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.note)) }, minLines = 2)
        Button({ vm.followup(FollowupIn(leadId, type, at!!, note.ifBlank { null }), report) }, Modifier.fillMaxWidth().heightIn(min = 56.dp),
            enabled = at != null && !busy) { Text(stringResource(R.string.save)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CheckInScreen(n: app.diala.ui.main.Nav, visitId: String, snack: SnackbarHostState, vm: VisitVm = hiltViewModel()) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val loc by vm.location.collectAsState()
    val photo by vm.photo.collectAsState()
    val busy by vm.busy.collectAsState()
    val checkedIn by vm.checkedIn.collectAsState()
    val cfg by vm.configRepo.config.collectAsState()
    var camera by remember { mutableStateOf(false) }
    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.locate() }
    LaunchedEffect(Unit) { perms.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.CAMERA)) }
    val report = reporter(snack)
    val reportBack = reporter(snack) { n.back() }
    val controller = remember { LifecycleCameraController(ctx).apply { setEnabledUseCases(LifecycleCameraController.IMAGE_CAPTURE); cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA } }

    Page(stringResource(R.string.visit_checkin), n) {
        Text(loc?.let { stringResource(R.string.gps_fix, "%.5f, %.5f".format(it.first, it.second), it.third.toInt()) } ?: stringResource(R.string.gps_waiting),
            style = MaterialTheme.typography.bodyLarge)
        OutlinedButton({ vm.locate() }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.refresh_gps)) }
        if (camera) {
            AndroidView({ PreviewView(it).apply { this.controller = controller; controller.bindToLifecycle(owner) } }, Modifier.fillMaxWidth().height(320.dp))
            Button({
                val f = File(File(ctx.cacheDir, "photos").apply { mkdirs() }, "raw-${UUID.randomUUID()}.jpg")
                controller.takePicture(ImageCapture.OutputFileOptions.Builder(f).build(), ContextCompat.getMainExecutor(ctx),
                    object : ImageCapture.OnImageSavedCallback {
                        override fun onImageSaved(r: ImageCapture.OutputFileResults) { vm.compress(f); camera = false }
                        override fun onError(e: ImageCaptureException) { camera = false }
                    })
            }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.take_photo)) }
        } else {
            OutlinedButton({ camera = true }, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = Phone.has(ctx, Manifest.permission.CAMERA)) {
                Text(if (photo != null) stringResource(R.string.photo_ready, (photo!!.length() / 1024).toInt()) else stringResource(R.string.add_photo))
            }
        }
        if (!checkedIn) Button({ vm.checkin(visitId, report) }, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = loc != null && !busy) {
            Text(stringResource(R.string.check_in_visit))
        }
        if (checkedIn) {
            var outcome by remember { mutableStateOf<String?>(null) }
            var note by remember { mutableStateOf("") }
            var next by remember { mutableStateOf<String?>(null) }
            var value by remember { mutableStateOf("") }
            var unit by remember { mutableStateOf("") }
            Text(stringResource(R.string.visit_outcome), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("interested" to R.string.vo_interested, "negotiation" to R.string.vo_negotiation, "booked" to R.string.vo_booked,
                    "not_interested" to R.string.vo_not_interested, "no_show" to R.string.vo_no_show, "reschedule" to R.string.vo_reschedule)
                    .forEach { (k, l) -> FilterChip(outcome == k, { outcome = k }, label = { Text(stringResource(l)) }) }
            }
            OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.note_next_step)) }, minLines = 2)
            if (outcome != "booked") DateTimeField(stringResource(R.string.next_followup_pick), next, { next = it })
            if (outcome == "booked") {
                OutlinedTextField(value, { value = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.booking_value_lakh)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                OutlinedTextField(unit, { unit = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.unit)) }, singleLine = true)
            }
            val leadForBooking = remember { mutableStateOf<String?>(null) }
            Button({
                vm.outcome(visitId, VisitOutcomeIn(outcome!!, note.ifBlank { null }, next)) { r ->
                    if (outcome == "booked" && r !is SubmitResult.Rejected) {
                        val o = (r as? SubmitResult.Sent)?.body as? kotlinx.serialization.json.JsonObject
                        val lead = (o?.get("lead_id") as? kotlinx.serialization.json.JsonPrimitive)?.content ?: leadForBooking.value
                        val project = (o?.get("project_id") as? kotlinx.serialization.json.JsonPrimitive)?.content
                        val v = value.toDoubleOrNull()?.times(100_000)
                        if (lead != null && v != null) vm.booking(BookingIn(lead, project?.takeIf { it != "null" }, unit.ifBlank { null }, v), reportBack)
                        else reportBack(r)
                    } else reportBack(r)
                }
            }, Modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = outcome != null && !busy && (outcome != "booked" || value.toDoubleOrNull() != null)) {
                Text(stringResource(R.string.save))
            }
        }
    }
}
