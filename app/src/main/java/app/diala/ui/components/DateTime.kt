package app.diala.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Event
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.diala.R
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** Button that picks a date then a time; value is an ISO-8601 string with offset. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateTimeField(label: String, value: String?, onChange: (String?) -> Unit, modifier: Modifier = Modifier) {
    var step by remember { mutableStateOf(0) }
    var date by remember { mutableStateOf<LocalDate?>(null) }
    val current = Fmt.parse(value)
    OutlinedButton({ step = 1 }, modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        Icon(Icons.Filled.Event, null)
        Text("  " + (current?.let { Fmt.dateTime(value) } ?: label))
    }
    if (step == 1) {
        val ds = rememberDatePickerState(
            initialSelectedDateMillis = (current?.toLocalDate() ?: LocalDate.now()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(onDismissRequest = { step = 0 }, confirmButton = {
            TextButton({
                date = ds.selectedDateMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() } ?: LocalDate.now()
                step = 2
            }) { Text(stringResource(R.string.next)) }
        }, dismissButton = {
            TextButton({ onChange(null); step = 0 }) { Text(stringResource(R.string.clear)) }
        }) { DatePicker(ds) }
    }
    if (step == 2) {
        val t = current?.toLocalTime() ?: LocalTime.of(11, 0)
        val ts = rememberTimePickerState(t.hour, t.minute, false)
        AlertDialog(onDismissRequest = { step = 0 }, text = { TimePicker(ts) }, confirmButton = {
            TextButton({
                val dt = ZonedDateTime.of(date ?: LocalDate.now(), LocalTime.of(ts.hour, ts.minute), ZoneId.systemDefault())
                onChange(Fmt.isoAt(dt)); step = 0
            }) { Text(stringResource(R.string.ok)) }
        }, dismissButton = { TextButton({ step = 0 }) { Text(stringResource(R.string.cancel)) } })
    }
}
