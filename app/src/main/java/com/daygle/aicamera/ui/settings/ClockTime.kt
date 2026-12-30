package com.daygle.aicamera.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.daygle.aicamera.ui.LocalUse24Hour
import com.daygle.aicamera.ui.timeFormatter
import java.time.LocalTime
import java.time.format.DateTimeParseException

/** The server's `HH:mm` as this app shows times. */
@Composable
internal fun clock(time: String): String =
    parseClock(time)?.format(timeFormatter(LocalUse24Hour.current)) ?: time

internal fun parseClock(time: String): LocalTime? = try {
    LocalTime.parse(time)
} catch (_: DateTimeParseException) {
    null
}

/** Picks a time of day, given and returned as the server's `HH:mm`. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimeDialog(title: String, current: String, onSet: (String) -> Unit, onDismiss: () -> Unit) {
    val start = parseClock(current) ?: LocalTime.MIDNIGHT
    val picker = rememberTimePickerState(start.hour, start.minute, LocalUse24Hour.current)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) { TimePicker(state = picker) }
        },
        confirmButton = {
            TextButton(onClick = {
                onSet(LocalTime.of(picker.hour, picker.minute).toString())
                onDismiss()
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
