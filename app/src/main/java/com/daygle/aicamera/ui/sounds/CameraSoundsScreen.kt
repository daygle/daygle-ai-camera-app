package com.daygle.aicamera.ui.sounds

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.daygle.aicamera.data.CameraSounds
import com.daygle.aicamera.data.ListeningCamera
import com.daygle.aicamera.data.SoundRule
import com.daygle.aicamera.data.model.SoundClass
import com.daygle.aicamera.data.model.SoundStatus
import com.daygle.aicamera.ui.PollWhile
import com.daygle.aicamera.ui.components.SettingsCard
import com.daygle.aicamera.ui.components.SettingsDivider
import com.daygle.aicamera.ui.components.SettingsRow
import com.daygle.aicamera.ui.components.SettingsSection
import com.daygle.aicamera.ui.components.SettingsSwitchRow
import com.daygle.aicamera.ui.settings.FieldKind
import com.daygle.aicamera.ui.settings.SaveBar
import com.daygle.aicamera.ui.settings.SettingField
import com.daygle.aicamera.ui.settings.SettingsSubScaffold
import com.daygle.aicamera.ui.settings.ValueDialog
import com.daygle.aicamera.ui.settings.plainNumber
import com.daygle.aicamera.ui.zones.ConfirmDialog
import com.daygle.aicamera.ui.zones.Note
import kotlinx.serialization.json.JsonPrimitive

/** The server raises anything lower to 0.1. */
private val CONFIDENCE = SettingField(
    "confidence_threshold", "Minimum Confidence", FieldKind.DECIMAL, 0.1, 1.0,
    help = "Allowed: 0.1 to 1. Less certain sounds are ignored on this camera.",
)

private val INTERVAL = SettingField(
    "detection_interval_seconds", "Check Interval", FieldKind.DECIMAL, 0.1, 0.5, unit = "seconds",
    help = "Allowed: 0.1 to 0.5. How often the server checks for sounds. Every check covers a full second, so short " +
        "sounds are never cut short. A longer interval uses less of the server's CPU.",
)

/**
 * Admins only: which sounds each camera listens for, how often it is checked
 * for them, how sure the server must be of them, and whether they are recorded.
 */
@Composable
fun CameraSoundsScreen(
    onBack: () -> Unit,
    onOpenColors: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: CameraSoundsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var confirmDiscard by remember { mutableStateOf(false) }
    val editor = state.editor
    val back: () -> Unit = {
        when {
            editor == null -> onBack()
            state.saving -> Unit
            editor.changed -> confirmDiscard = true
            else -> viewModel.closeCamera()
        }
    }
    BackHandler(enabled = editor != null, onBack = back)
    LaunchedEffect(state.message) {
        state.message?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            viewModel.consumeMessage()
        }
    }

    // It takes the server a moment to find out that a stream has no sound.
    PollWhile(active = editor?.camera?.sounds?.enabled == true, poll = viewModel::refreshStatus)

    // Each page keeps its own scroll position.
    key(editor?.camera?.id) {
        if (editor == null) {
            CameraList(state, onBack, viewModel::openCamera, onOpenColors, viewModel::load, modifier)
        } else {
            SettingsSubScaffold(
                title = editor.camera.name,
                onBack = back,
                modifier = modifier,
                bottomBar = {
                    SaveBar(
                        canSave = editor.changed,
                        canDiscard = editor.changed,
                        saving = state.saving,
                        message = null,
                        error = state.saveError,
                        onSave = viewModel::save,
                        onDiscard = viewModel::discard,
                        saveLabel = "Save Sounds",
                    )
                },
            ) {
                CameraPage(editor, state, viewModel::edit)
            }
        }
    }

    if (confirmDiscard) {
        ConfirmDialog(
            title = "Discard unsaved changes?",
            text = "Your unsaved changes will be lost.",
            action = "Discard",
            onConfirm = viewModel::closeCamera,
            onDismiss = { confirmDiscard = false },
        )
    }
    if (state.changedElsewhere) {
        AlertDialog(
            onDismissRequest = viewModel::keepEditing,
            title = { Text("Sounds changed elsewhere") },
            text = {
                Text(
                    "Someone changed the same setting since you opened this camera, so nothing was saved. " +
                        "Loading the latest settings discards your changes here.",
                )
            },
            confirmButton = { TextButton(onClick = viewModel::loadLatest) { Text("Load Latest") } },
            dismissButton = { TextButton(onClick = viewModel::keepEditing) { Text("Keep Editing") } },
        )
    }
}

/** What a camera listens for, for the list of cameras. */
internal fun soundsNote(sounds: CameraSounds, classes: List<SoundClass>): String {
    val chosen = classes.filter { sounds.rule(it.id)?.enabled == true }.joinToString { it.displayName }.ifEmpty { "No sounds chosen" }
    return if (sounds.enabled) chosen else "Off · $chosen"
}

/** Whether the camera is being listened to, or why not. Null when that isn't known. */
internal fun listeningNote(editor: SoundsEditor, status: SoundStatus?): String? {
    val camera = editor.camera
    // The server only knows how it goes with what is saved.
    if (editor.changed) return if (editor.sounds.nothingChosen) CHOOSE else null
    if (!camera.sounds.enabled) return null
    if (camera.sounds.nothingChosen) return CHOOSE
    if (!camera.streams) return "Not listening: this camera has no stream."
    val detector = status?.detector.orEmpty()
    val problem = detector.substringAfter(':', "").trim().takeIf { detector.startsWith("error") || detector.startsWith("unavailable") }
    return when {
        status == null -> null
        status.backend == "unavailable" -> "Not listening: ${status.backendReason ?: "the server's sound model isn't available"}"
        problem != null -> "Not listening: ${problem.ifEmpty { "the server gave no reason" }}"
        status.backend == "loading" -> "Loading the server's sound model…"
        status.running -> "Listening"
        else -> "Not listening yet"
    }
}

private const val CHOOSE = "Not listening: choose a sound below."
private val CameraSounds.nothingChosen: Boolean get() = enabled && rules.none { it.enabled }

@Composable
private fun CameraList(
    state: CameraSoundsUiState,
    onBack: () -> Unit,
    onOpen: (ListeningCamera) -> Unit,
    onOpenColors: () -> Unit,
    onReload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsSubScaffold(
        title = "Camera Sounds",
        onBack = onBack,
        modifier = modifier,
        actions = {
            IconButton(onClick = onReload, enabled = !state.loading) {
                Icon(Icons.Filled.Refresh, contentDescription = "Reload Cameras")
            }
        },
    ) {
        if (state.loading) {
            CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).padding(top = 32.dp))
            return@SettingsSubScaffold
        }
        if (state.error != null || state.cameras.isEmpty()) {
            Text(
                state.error ?: "There are no cameras yet. Add one in the web dashboard.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 32.dp),
            )
            OutlinedButton(onClick = onReload, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Try Again") }
            return@SettingsSubScaffold
        }
        Note("The server can listen to a camera's microphone for sounds such as a doorbell or breaking glass.")
        SettingsSection(title = "Cameras", icon = Icons.Filled.Videocam) {
            state.cameras.forEachIndexed { index, camera ->
                if (index > 0) SettingsDivider()
                SettingsRow(title = camera.name, subtitle = soundsNote(camera.sounds, state.classes), onClick = { onOpen(camera) })
            }
        }
        SettingsCard {
            SettingsRow(title = "Sound Colours", subtitle = "How each sound is shown on the server's web pages", onClick = onOpenColors)
        }
    }
}

@Composable
private fun CameraPage(editor: SoundsEditor, state: CameraSoundsUiState, onEdit: ((SoundsEditor) -> SoundsEditor) -> Unit) {
    val enabled = !state.saving
    val sounds = editor.sounds
    SettingsSection(title = "Sound Detection", icon = Icons.Filled.Hearing) {
        SettingsSwitchRow(
            title = "Listen for Sounds",
            subtitle = listeningNote(editor, state.status) ?: "Uses the sound in the camera's stream.",
            checked = sounds.enabled,
            enabled = enabled,
            onCheckedChange = { on -> onEdit { it.copy(sounds = it.sounds.withEnabled(on)) } },
        )
        sounds.interval?.let { interval ->
            SettingsDivider()
            NumberRow(INTERVAL, interval, enabled) { seconds -> onEdit { it.copy(sounds = it.sounds.withInterval(seconds)) } }
        }
    }
    SettingsSection(title = "Sounds", icon = Icons.Filled.GraphicEq) {
        state.classes.forEachIndexed { index, sound ->
            if (index > 0) SettingsDivider()
            SettingsSwitchRow(
                title = sound.displayName,
                subtitle = sound.description.ifBlank { null },
                checked = sounds.rule(sound.id)?.enabled == true,
                enabled = enabled,
                onCheckedChange = { on -> onEdit { it.withSound(sound, on) } },
            )
        }
    }
    state.classes.forEach { sound ->
        val rule = sounds.rule(sound.id)?.takeIf { it.enabled } ?: return@forEach
        key(sound.id) {
            SoundSection(sound, rule, enabled, onEdit = { change -> onEdit { it.withRule(sound.id, change) } })
        }
    }
    Note(
        "A sound that is turned off keeps its settings. When a sound is listened for, and who is told about it, " +
            "is set in Settings > Alerts, once it is saved here.",
    )
}

/** How one sound is listened for. */
@Composable
private fun SoundSection(sound: SoundClass, rule: SoundRule, enabled: Boolean, onEdit: ((SoundRule) -> SoundRule) -> Unit) {
    SettingsSection(title = sound.displayName, icon = Icons.Filled.GraphicEq) {
        NumberRow(CONFIDENCE, rule.confidence ?: sound.threshold, enabled) { confidence -> onEdit { it.withConfidence(confidence) } }
        SettingsDivider()
        SettingsSwitchRow(
            title = "Record",
            subtitle = "Save a clip when this is heard.",
            checked = rule.records,
            enabled = enabled,
            onCheckedChange = { on -> onEdit { it.withRecords(on) } },
        )
    }
}

@Composable
private fun NumberRow(field: SettingField, value: Double, enabled: Boolean, onSet: (Double) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    if (editing) {
        ValueDialog(
            field = field,
            current = plainNumber(value.toString()),
            onSet = { onSet(it.toDouble()) },
            onDismiss = { editing = false },
        )
    }
    SettingsRow(title = field.label, value = field.summary(JsonPrimitive(value)), enabled = enabled, onClick = { editing = true })
}
