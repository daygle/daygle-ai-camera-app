package com.daygle.aicamera.ui.zones

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DoNotDisturbOn
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.daygle.aicamera.data.FACE
import com.daygle.aicamera.data.MOTION
import com.daygle.aicamera.data.Zone
import com.daygle.aicamera.data.ZonedCamera
import com.daygle.aicamera.ui.components.SettingsDivider
import com.daygle.aicamera.ui.components.SettingsRow
import com.daygle.aicamera.ui.components.SettingsSection
import com.daygle.aicamera.ui.components.SettingsSwitchRow
import com.daygle.aicamera.ui.formatEventLabel
import com.daygle.aicamera.ui.settings.EditDialog
import com.daygle.aicamera.ui.settings.SaveBar
import com.daygle.aicamera.ui.settings.SearchDialog
import com.daygle.aicamera.ui.settings.SettingsSubScaffold
import com.daygle.aicamera.ui.settings.counted

/**
 * Admins only: the zones of each camera. A camera opens to its picture with
 * the zones on it, a zone to its shape and what it detects, and one of those
 * to when it counts. All of a camera's zones are saved together.
 */
@Composable
fun CameraZonesScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: CameraZonesViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var confirmDiscard by remember { mutableStateOf(false) }
    val editor = state.editor
    val back: () -> Unit = {
        when {
            editor == null -> onBack()
            state.saving -> Unit
            editor.back() != null -> viewModel.edit { it.back() ?: it }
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

    // Each page keeps its own scroll position.
    key(editor?.camera?.id, editor?.openZone?.id, editor?.rule) {
        if (editor == null) {
            CameraList(state, onBack, viewModel::openCamera, viewModel::load, modifier)
        } else {
            val zone = editor.openZone
            val rule = editor.openRule
            var confirmDelete by remember { mutableStateOf(false) }
            if (confirmDelete && zone != null) {
                ConfirmDialog(
                    title = "Delete ${zone.name}?",
                    text = deleteNote(zone),
                    action = "Delete",
                    onConfirm = { viewModel.edit { it.withoutOpenZone() } },
                    onDismiss = { confirmDelete = false },
                )
            }
            SettingsSubScaffold(
                title = when {
                    zone == null -> editor.camera.name
                    rule == null -> zone.name
                    else -> "${formatEventLabel(rule.label)} in ${zone.name}"
                },
                onBack = back,
                modifier = modifier,
                actions = {
                    if (editor.history.isNotEmpty() && editor.mode != PictureMode.DRAW) {
                        IconButton(onClick = { viewModel.edit { it.undo() } }, enabled = !state.saving) {
                            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = "Undo")
                        }
                    }
                    if (rule == null) {
                        IconButton(onClick = viewModel::refreshPicture) {
                            Icon(Icons.Filled.Refresh, contentDescription = "New Picture")
                        }
                    }
                    if (zone != null && rule == null) {
                        IconButton(onClick = { confirmDelete = true }, enabled = !state.saving) {
                            Icon(Icons.Filled.Delete, contentDescription = "Delete Zone")
                        }
                    }
                },
                bottomBar = {
                    SaveBar(
                        // Not halfway through a new shape, which would be lost.
                        canSave = editor.changed && editor.mode != PictureMode.DRAW,
                        canDiscard = editor.changed,
                        saving = state.saving,
                        message = null,
                        error = state.saveError,
                        onSave = viewModel::save,
                        onDiscard = { viewModel.edit { it.discarded() } },
                        saveLabel = "Save Zones",
                    )
                },
            ) {
                when {
                    zone == null -> CameraPage(editor, state, viewModel::edit)
                    rule == null -> ZonePage(zone, editor, state, viewModel::edit, viewModel::loadLabels)
                    else -> RulePage(rule, enabled = !state.saving, onEdit = viewModel::edit)
                }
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
            title = { Text("Zones changed elsewhere") },
            text = {
                Text(
                    "Someone changed the same zone since you opened this camera, so nothing was saved. " +
                        "Loading the latest zones discards your changes here.",
                )
            },
            confirmButton = { TextButton(onClick = viewModel::loadLatest) { Text("Load Latest") } },
            dismissButton = { TextButton(onClick = viewModel::keepEditing) { Text("Keep Editing") } },
        )
    }
}

/** What else goes with [zone]. */
internal fun deleteNote(zone: Zone): String {
    val rules = zone.rules.size
    val lost = listOfNotNull(
        counted(rules, "detection").takeIf { rules > 0 },
        zone.webOnlyRules.joinToString().ifEmpty { null },
    )
    val also = if (lost.isEmpty()) "" else "Its ${lost.joinToString(", ")} and their alerts go with it. "
    return also + "The zone is deleted when you save."
}

/** What [zone] detects, for the list of zones. */
internal fun zoneNote(zone: Zone): String {
    val active = zone.rules.filter { it.enabled }.map { formatEventLabel(it.label) }.distinct() + zone.webOnlyRules
    val detects = if (active.isEmpty()) "Detects nothing yet" else active.joinToString()
    return if (zone.enabled) detects else "Off · $detects"
}

@Composable
private fun CameraList(
    state: CameraZonesUiState,
    onBack: () -> Unit,
    onOpen: (ZonedCamera) -> Unit,
    onReload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsSubScaffold(
        title = "Camera Zones",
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
        Note("A zone is an area of a camera's picture, with the objects, motion and faces to detect there.")
        SettingsSection(title = "Cameras", icon = Icons.Filled.Videocam) {
            state.cameras.forEachIndexed { index, camera ->
                if (index > 0) SettingsDivider()
                SettingsRow(
                    title = camera.name,
                    subtitle = camera.zones.joinToString { if (it.enabled) it.name else "${it.name} (off)" }.ifEmpty { "No zones" },
                    onClick = { onOpen(camera) },
                )
            }
        }
    }
}

@Composable
private fun ColumnScope.CameraPage(editor: ZonesEditor, state: CameraZonesUiState, onEdit: ((ZonesEditor) -> ZonesEditor) -> Unit) {
    val enabled = !state.saving
    ZonePicture(state.pictureUrl, editor, enabled, onEdit, Modifier.align(Alignment.CenterHorizontally))
    if (editor.mode == PictureMode.DRAW) {
        DrawTools(editor, enabled, onEdit)
        return
    }
    Tools {
        Button(onClick = { onEdit { it.copy(mode = PictureMode.DRAW) } }, enabled = enabled) { Text("Draw a Zone") }
        OutlinedButton(
            onClick = { System.currentTimeMillis().let { now -> onEdit { it.withNewZone(Zone.FULL_PICTURE, now) } } },
            enabled = enabled,
        ) { Text("Full Picture") }
    }
    if (editor.zones.isEmpty()) {
        Note("This camera has no zones. Draw one on the picture, or add one that covers the full picture.")
        return
    }
    SettingsSection(title = "Zones", icon = Icons.Filled.Crop) {
        editor.zones.forEachIndexed { index, zone ->
            if (index > 0) SettingsDivider()
            SettingsRow(
                title = zone.name,
                subtitle = zoneNote(zone),
                enabled = enabled,
                action = { Box(Modifier.size(16.dp).background(zoneColor(index, zone), CircleShape)) },
                onClick = { onEdit { it.copy(zone = index) } },
            )
        }
    }
}

@Composable
private fun ColumnScope.ZonePage(
    zone: Zone,
    editor: ZonesEditor,
    state: CameraZonesUiState,
    onEdit: ((ZonesEditor) -> ZonesEditor) -> Unit,
    onLoadLabels: () -> Unit,
) {
    val enabled = !state.saving
    ZonePicture(state.pictureUrl, editor, enabled, onEdit, Modifier.align(Alignment.CenterHorizontally))
    when (editor.mode) {
        PictureMode.DRAW -> {
            DrawTools(editor, enabled, onEdit)
            return
        }
        PictureMode.SHAPE -> {
            Note("Drag a corner to move it, a + to add one, or the middle of the zone to move all of it. Tap a corner to remove it.")
            Tools {
                Button(onClick = { onEdit { it.copy(mode = PictureMode.VIEW, corner = null) } }, enabled = enabled) { Text("Done") }
                OutlinedButton(
                    onClick = { onEdit { it.withoutCorner() } },
                    enabled = enabled && editor.corner != null && zone.points.size > 3,
                ) { Text("Remove Corner") }
                    }
        }
        PictureMode.VIEW -> Tools {
            Button(onClick = { onEdit { it.copy(mode = PictureMode.SHAPE) } }, enabled = enabled) { Text("Edit Shape") }
            OutlinedButton(onClick = { onEdit { it.copy(mode = PictureMode.DRAW) } }, enabled = enabled) { Text("Draw Again") }
            if (!zone.coversPicture) {
                OutlinedButton(
                    onClick = { onEdit { editor -> editor.withOpenZone { it.withPoints(Zone.FULL_PICTURE) } } },
                    enabled = enabled,
                ) { Text("Full Picture") }
            }
            }
    }

    var naming by remember { mutableStateOf(false) }
    if (naming) NameDialog(zone.name, { name -> onEdit { editor -> editor.withOpenZone { it.withName(name) } } }) { naming = false }
    SettingsSection(title = "Zone", icon = Icons.Filled.Crop) {
        SettingsRow(title = "Name", value = zone.name, enabled = enabled, onClick = { naming = true })
        SettingsDivider()
        SettingsSwitchRow(
            title = "Enabled",
            subtitle = "While off, this zone detects, records and alerts on nothing.",
            checked = zone.enabled,
            enabled = enabled,
            onCheckedChange = { on -> onEdit { editor -> editor.withOpenZone { it.withEnabled(on) } } },
        )
    }

    DetectionSection(zone, state, enabled, onEdit, onLoadLabels)

    if (zone.ignoredSpots.isNotEmpty()) {
        SettingsSection(title = "Ignored Spots", icon = Icons.Filled.DoNotDisturbOn) {
            zone.ignoredSpots.forEachIndexed { index, spot ->
                if (index > 0) SettingsDivider()
                SettingsRow(
                    title = formatEventLabel(spot.label),
                    subtitle = if (zone.contains(spot.center)) {
                        "Not detected inside the spot on the picture."
                    } else {
                        "This spot is outside the zone, so it has no effect."
                    },
                    action = {
                        TextButton(onClick = { onEdit { editor -> editor.withOpenZone { it.withoutSpot(index) } } }, enabled = enabled) {
                            Text("Remove")
                        }
                    },
                )
            }
        }
    }
    if (zone.webOnlyRules.isNotEmpty()) {
        Note(
            "Also in this zone: ${zone.webOnlyRules.joinToString()}. Change those on the web Zones page." +
                if (zone.line != null) " The dashed white line is for Line Crossing, and stays where it is when the zone moves." else "",
        )
    }
}

@Composable
private fun DetectionSection(
    zone: Zone,
    state: CameraZonesUiState,
    enabled: Boolean,
    onEdit: ((ZonesEditor) -> ZonesEditor) -> Unit,
    onLoadLabels: () -> Unit,
) {
    var adding by remember { mutableStateOf(false) }
    val labels = state.labels
    if (adding && labels != null) {
        SearchDialog(
            title = "Add Object",
            options = { query -> labels.filter { it != MOTION && it != FACE && formatEventLabel(it).contains(query.trim(), ignoreCase = true) }.map { it to formatEventLabel(it) } },
            selectedKey = null,
            onSelect = { label -> System.currentTimeMillis().let { now -> onEdit { it.openingRule(label, now) } } },
            onDismiss = { adding = false },
        )
    }
    SettingsSection(title = "What to Detect", icon = Icons.Filled.CenterFocusStrong) {
        zone.rules.forEachIndexed { index, rule ->
            if (rule.isObject) {
                SettingsRow(
                    title = formatEventLabel(rule.label),
                    subtitle = ruleNote(rule),
                    enabled = enabled,
                    onClick = { onEdit { it.copy(rule = index) } },
                )
                SettingsDivider()
            }
        }
        SettingsRow(
            title = "Add Object",
            subtitle = when {
                labels != null -> null
                state.labelsError != null -> "${state.labelsError} Tap to try again."
                else -> "Loading objects…"
            },
            enabled = enabled && (labels != null || state.labelsError != null),
            onClick = { if (labels != null) adding = true else onLoadLabels() },
            action = {
                Icon(
                    Icons.Filled.Add,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            },
        )
        for (label in listOf(MOTION, FACE)) {
            SettingsDivider()
            val rule = zone.rules.firstOrNull { it.label == label }
            SettingsRow(
                title = if (label == MOTION) "Motion" else "Faces",
                subtitle = rule?.let(::ruleNote)
                    ?: if (label == MOTION) "Off. Tap to detect movement here." else "Off. Tap to detect and recognize faces here.",
                enabled = enabled,
                onClick = { System.currentTimeMillis().let { now -> onEdit { it.openingRule(label, now) } } },
            )
        }
    }
    if (zone.rules.none { it.enabled }) {
        Note("Until this zone has something to detect, it does not record or alert.")
    }
}

/** While corners are being placed, for a new zone or a new shape. */
@Composable
private fun DrawTools(editor: ZonesEditor, enabled: Boolean, onEdit: ((ZonesEditor) -> ZonesEditor) -> Unit) {
    Note(
        if (editor.drawing.size < 3) {
            "Tap the picture at each corner of the zone, going around it."
        } else {
            "Tap the first corner again, or Finish, to close the zone."
        },
    )
    Tools {
        Button(
            onClick = { System.currentTimeMillis().let { now -> onEdit { it.finishDrawing(now) } } },
            enabled = enabled && editor.drawing.size >= 3,
        ) { Text("Finish") }
        OutlinedButton(
            onClick = { onEdit { it.copy(drawing = it.drawing.dropLast(1)) } },
            enabled = enabled && editor.drawing.isNotEmpty(),
        ) { Text("Remove Last") }
        TextButton(onClick = { onEdit { it.copy(mode = PictureMode.VIEW, drawing = emptyList()) } }, enabled = enabled) { Text("Cancel") }
    }
}

@Composable
private fun Tools(content: @Composable () -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) { content() }
}

@Composable
private fun NameDialog(current: String, onSet: (String) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue(current, TextRange(current.length))) }
    EditDialog(
        title = "Zone Name",
        canSet = text.text.isNotBlank(),
        onSet = {
            onSet(text.text)
            onDismiss()
        },
        onDismiss = onDismiss,
    ) { focus ->
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
    }
}

@Composable
internal fun ConfirmDialog(title: String, text: String, action: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onConfirm()
            }) { Text(action, color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
internal fun Note(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
}
