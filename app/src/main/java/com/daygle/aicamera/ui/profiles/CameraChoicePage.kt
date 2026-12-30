package com.daygle.aicamera.ui.profiles

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.daygle.aicamera.ui.LocalUse24Hour
import com.daygle.aicamera.ui.components.SettingsDivider
import com.daygle.aicamera.ui.components.SettingsRow
import com.daygle.aicamera.ui.components.SettingsSection
import com.daygle.aicamera.ui.settings.EditDialog
import com.daygle.aicamera.ui.settings.SaveBar
import com.daygle.aicamera.ui.settings.SelectionDialog
import com.daygle.aicamera.ui.settings.SettingsSubScaffold
import com.daygle.aicamera.ui.settings.choiceLabel
import com.daygle.aicamera.ui.timeFormatter
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeParseException

/** The row whose dialog is open. */
private enum class Editing { DAY_PROFILE, NIGHT_PROFILE, SOURCE, LOCATION, DAY_START, NIGHT_START, TIMEZONE, ACTIVE }

private val sources = listOf(
    "solar" to "Sunrise and Sunset",
    "schedule" to "Set Times",
    "onvif" to "Camera's Night Mode (ONVIF)",
    "manual" to "By Hand",
)

/** The Day and Night profile of one camera, and what switches it between them. */
@Composable
internal fun CameraChoicePage(
    editor: CameraChoiceEditor,
    state: CameraProfilesUiState,
    onBack: () -> Unit,
    onProfile: (String, String?) -> Unit,
    onSource: (String) -> Unit,
    onActive: (String) -> Unit,
    onStart: (String, String) -> Unit,
    onTimezone: (String) -> Unit,
    onLocation: (Coordinates) -> Unit,
    onSave: () -> Unit,
    onDiscard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var editing by remember { mutableStateOf<Editing?>(null) }
    val dismiss = { editing = null }
    val stored = editor.camera.choice
    when (editing) {
        null -> Unit
        Editing.DAY_PROFILE -> SelectionDialog(
            title = "Day Profile",
            options = state.choices("day", stored.dayProfileId),
            selectedKey = editor.dayProfileId,
            onSelect = { onProfile("day", it) },
            onDismiss = dismiss,
        )
        Editing.NIGHT_PROFILE -> SelectionDialog(
            title = "Night Profile",
            options = state.choices("night", stored.nightProfileId),
            selectedKey = editor.nightProfileId,
            onSelect = { onProfile("night", it) },
            onDismiss = dismiss,
        )
        Editing.SOURCE -> SelectionDialog("Switch Between Day and Night", sources, editor.source, onSource, dismiss)
        Editing.LOCATION -> LocationDialog(editor.location, onLocation, dismiss)
        Editing.DAY_START -> StartDialog("Day Starts", editor.dayStart, { onStart("day", it) }, dismiss)
        Editing.NIGHT_START -> StartDialog("Night Starts", editor.nightStart, { onStart("night", it) }, dismiss)
        Editing.TIMEZONE -> TimezoneDialog(editor.timezone, onTimezone, dismiss)
        Editing.ACTIVE -> SelectionDialog(
            title = "In Use Now",
            options = listOf("day", "night").map { it to choiceLabel(it) },
            selectedKey = editor.active,
            onSelect = onActive,
            onDismiss = dismiss,
        )
    }
    SettingsSubScaffold(
        title = editor.camera.displayName,
        onBack = onBack,
        modifier = modifier,
        bottomBar = {
            SaveBar(
                canSave = editor.canSave,
                canDiscard = editor.changed,
                saving = state.saving,
                message = if (editor.changed && !editor.canSave) "Set the location to follow the sun." else null,
                error = state.saveError,
                onSave = onSave,
                onDiscard = onDiscard,
            )
        },
    ) {
        @Composable
        fun Row(title: String, value: String, opens: Editing?, subtitle: String? = null) = SettingsRow(
            title = title,
            subtitle = subtitle,
            value = value,
            enabled = !state.saving,
            onClick = opens?.let { { editing = it } },
        )

        SettingsSection(title = "Profiles", icon = Icons.Filled.Videocam) {
            Row("Day Profile", state.profileName("day", editor.dayProfileId), Editing.DAY_PROFILE)
            SettingsDivider()
            Row("Night Profile", state.profileName("night", editor.nightProfileId), Editing.NIGHT_PROFILE)
        }
        SettingsSection(title = "Day & Night Switching", icon = Icons.Filled.Schedule) {
            Row("Switch", sources.firstOrNull { it.first == editor.source }?.second ?: editor.source, Editing.SOURCE)
            SettingsDivider()
            if (editor.source == "solar") {
                Row("Location", editor.location?.toString() ?: "Not Set", Editing.LOCATION)
                SettingsDivider()
            }
            if (editor.usesTimes) {
                Row("Day Starts", clock(editor.dayStart), Editing.DAY_START)
                SettingsDivider()
                Row("Night Starts", clock(editor.nightStart), Editing.NIGHT_START)
                SettingsDivider()
            }
            if (!editor.manual) {
                Row("Timezone", editor.timezone, Editing.TIMEZONE)
                SettingsDivider()
            }
            if (editor.source == "solar" && editor.location != null) {
                SettingsRow(
                    title = "Today",
                    subtitle = state.sunError,
                    value = state.sunTimes?.let { "Sunrise ${clock(it.sunrise)}, sunset ${clock(it.sunset)}" }
                        ?: if (state.sunError == null) "Working it out…" else null,
                )
                SettingsDivider()
            }
            Row(
                title = "In Use Now",
                value = choiceLabel(editor.active),
                opens = Editing.ACTIVE.takeIf { editor.manual },
                subtitle = if (editor.manual) "It stays on this one until you change it." else null,
            )
        }
        when (editor.source) {
            "onvif" -> Note("Follows the camera's infrared night mode. The times are used when the camera doesn't report it.")
            "solar" -> Note("The server works out sunrise and sunset again every day.")
        }
        if (editor.usesTimes && editor.dayStart == editor.nightStart) {
            Note("Day and night start at the same time, so the Night profile is never used.")
        }
        if (editor.removesLocation) {
            Note(
                "Saving removes this camera's location (${editor.camera.location}). " +
                    "While it has one, the server always switches at sunrise and sunset.",
            )
        }
    }
}

/** What makes a camera change between its Day and Night profile. */
internal fun switchingNote(source: String): String = when (source) {
    "solar" -> "Switches at sunrise and sunset."
    "schedule" -> "Switches at set times."
    "onvif" -> "Follows the camera's night mode."
    else -> "Switched by hand."
}

/** The server's `HH:mm` as this app shows times. */
@Composable
private fun clock(time: String): String =
    parseTime(time)?.format(timeFormatter(LocalUse24Hour.current)) ?: time

private fun parseTime(time: String): LocalTime? = try {
    LocalTime.parse(time)
} catch (_: DateTimeParseException) {
    null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StartDialog(title: String, current: String, onSet: (String) -> Unit, onDismiss: () -> Unit) {
    val start = parseTime(current) ?: LocalTime.MIDNIGHT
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

@Composable
private fun LocationDialog(current: Coordinates?, onSet: (Coordinates) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        val initial = current?.toString().orEmpty()
        mutableStateOf(TextFieldValue(initial, TextRange(initial.length)))
    }
    val parsed = Coordinates.parse(text.text)
    val submit = {
        if (parsed != null) {
            onSet(parsed)
            onDismiss()
        }
    }
    EditDialog("Location", parsed != null, submit, onDismiss) { focus ->
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text("Latitude, longitude") },
            placeholder = { Text("-33.8688, 151.2093") },
            supportingText = { Text("Copy them from a map: in Google Maps, hold a spot to see them.") },
            isError = parsed == null && text.text.isNotBlank(),
            singleLine = true,
            // Number keyboards can lack the minus and the comma.
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
    }
}

/** The phone's timezone and [current] first, then the rest by name. */
internal fun timezones(current: String, phone: String = ZoneId.systemDefault().id): List<String> =
    // Region/City names, which are the ones the server is sure to know.
    (listOf(phone, current, "UTC").filter { it == "UTC" || it == current || '/' in it } +
        ZoneId.getAvailableZoneIds().filter { '/' in it && !it.startsWith("Etc/") && !it.startsWith("SystemV/") }.sorted())
        .distinct()

/** Those that contain [query], however its words are separated. */
internal fun List<String>.matching(query: String): List<String> {
    val words = query.trim().replace(' ', '_')
    return filter { it.contains(words, ignoreCase = true) }
}

@Composable
private fun TimezoneDialog(current: String, onSelect: (String) -> Unit, onDismiss: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val all = remember(current) { timezones(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Timezone") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Search") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    items(all.matching(query), key = { it }) { zone ->
                        Text(
                            zone.replace('_', ' '),
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (zone == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onSelect(zone)
                                    onDismiss()
                                }
                                .padding(vertical = 12.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
