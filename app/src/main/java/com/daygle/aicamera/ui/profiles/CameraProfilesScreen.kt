package com.daygle.aicamera.ui.profiles

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.maxLengthTrim
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.daygle.aicamera.data.model.CameraProfile
import com.daygle.aicamera.data.model.ProfiledCamera
import com.daygle.aicamera.ui.components.SettingsDivider
import com.daygle.aicamera.ui.components.SettingsRow
import com.daygle.aicamera.ui.components.SettingsSection
import com.daygle.aicamera.ui.components.rememberSyncedTextFieldState
import com.daygle.aicamera.ui.settings.FieldKind
import com.daygle.aicamera.ui.settings.SaveBar
import com.daygle.aicamera.ui.settings.SelectionDialog
import com.daygle.aicamera.ui.settings.SettingField
import com.daygle.aicamera.ui.settings.SettingsSubScaffold
import com.daygle.aicamera.ui.settings.ValueDialog
import com.daygle.aicamera.ui.settings.choiceLabel
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Admins only: the Day and Night profiles cameras choose from. Lists them, and
 * opens one to view (built-in), edit, duplicate or delete, or a blank one to create.
 * A camera opens to choose which of them it uses.
 */
@Composable
fun CameraProfilesScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: CameraProfilesViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var confirmDiscard by remember { mutableStateOf(false) }
    val editor = state.editor
    val cameraEditor = state.cameraEditor
    val open = editor != null || cameraEditor != null
    val back: () -> Unit = {
        when {
            !open -> onBack()
            state.saving -> Unit
            editor?.changed == true || cameraEditor?.changed == true -> confirmDiscard = true
            else -> viewModel.close()
        }
    }
    BackHandler(enabled = open, onBack = back)
    LaunchedEffect(state.message) {
        state.message?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            viewModel.consumeMessage()
        }
    }

    // Each page keeps its own scroll position.
    key(editor?.profile, cameraEditor?.camera) {
        if (cameraEditor != null) {
            CameraChoicePage(
                editor = cameraEditor,
                state = state,
                onBack = back,
                onProfile = viewModel::chooseProfile,
                onActive = viewModel::chooseActive,
                onSave = viewModel::saveCamera,
                onDiscard = viewModel::discard,
                modifier = modifier,
            )
        } else if (editor == null) {
            ProfileList(
                state = state,
                onBack = onBack,
                onOpenCamera = viewModel::openCamera,
                onOpen = viewModel::open,
                onCreate = viewModel::create,
                onReload = viewModel::load,
                modifier = modifier,
            )
        } else {
            ProfileEditorPage(
                editor = editor,
                defaults = state.defaults,
                saving = state.saving,
                deleting = state.deleting,
                error = state.saveError,
                onBack = back,
                onName = viewModel::setName,
                onField = viewModel::setField,
                onDuplicate = viewModel::duplicate,
                onDelete = viewModel::delete,
                onSave = viewModel::save,
                onDiscard = viewModel::discard,
                modifier = modifier,
            )
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Discard unsaved changes?") },
            text = { Text("Your unsaved changes will be lost.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    viewModel.close()
                }) { Text("Discard") }
            },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ProfileList(
    state: CameraProfilesUiState,
    onBack: () -> Unit,
    onOpenCamera: (ProfiledCamera) -> Unit,
    onOpen: (CameraProfile) -> Unit,
    onCreate: (String) -> Unit,
    onReload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsSubScaffold(
        title = "Camera Profiles",
        onBack = onBack,
        modifier = modifier,
        actions = {
            IconButton(onClick = onReload, enabled = !state.loading) {
                Icon(Icons.Filled.Refresh, contentDescription = "Reload Profiles")
            }
        },
    ) {
        if (state.loading) {
            CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).padding(top = 32.dp))
            return@SettingsSubScaffold
        }
        if (state.error != null) {
            Text(
                state.error,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 32.dp),
            )
            OutlinedButton(onClick = onReload, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Try Again") }
            return@SettingsSubScaffold
        }
        Note(
            "Named sets of detection settings for day or night. Choose one of each per camera; " +
                "editing one updates every camera that uses it.",
        )
        if (state.cameras.isNotEmpty()) {
            SettingsSection(title = "Cameras", icon = Icons.Filled.Videocam) {
                state.cameras.forEachIndexed { index, camera ->
                    if (index > 0) SettingsDivider()
                    val choice = camera.choice
                    SettingsRow(
                        title = camera.displayName,
                        subtitle = "Day: ${state.profileName("day", choice.dayProfileId)}\n" +
                            "Night: ${state.profileName("night", choice.nightProfileId)}\n" +
                            "${choiceLabel(choice.active)} is in use now",
                        onClick = { onOpenCamera(camera) },
                    )
                }
            }
        }
        for (mode in listOf("day", "night")) {
            SettingsSection(
                title = "${choiceLabel(mode)} Profiles",
                icon = if (mode == "day") Icons.Filled.LightMode else Icons.Filled.NightsStay,
            ) {
                SettingsRow(
                    title = "New ${choiceLabel(mode)} Profile",
                    onClick = { onCreate(mode) },
                    action = {
                        Icon(
                            Icons.Filled.Add,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                )
                for (profile in state.profiles(mode)) {
                    SettingsDivider()
                    SettingsRow(title = profile.name, subtitle = profile.usage(), onClick = { onOpen(profile) })
                }
            }
        }
    }
}

/** The Day and Night profile of one camera, and which is in use. */
@Composable
private fun CameraChoicePage(
    editor: CameraChoiceEditor,
    state: CameraProfilesUiState,
    onBack: () -> Unit,
    onProfile: (String, String?) -> Unit,
    onActive: (String) -> Unit,
    onSave: () -> Unit,
    onDiscard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    /** `day`, `night` or `active`: the row whose dialog is open. */
    var editing by remember { mutableStateOf<String?>(null) }
    val stored = editor.camera.choice
    when (val row = editing) {
        null -> Unit
        "active" -> SelectionDialog(
            title = "In Use Now",
            options = listOf("day", "night").map { it to choiceLabel(it) },
            selectedKey = editor.active,
            onSelect = onActive,
            onDismiss = { editing = null },
        )
        else -> SelectionDialog(
            title = "${choiceLabel(row)} Profile",
            options = state.choices(row, if (row == "night") stored.nightProfileId else stored.dayProfileId),
            selectedKey = editor.profileId(row),
            onSelect = { onProfile(row, it) },
            onDismiss = { editing = null },
        )
    }
    SettingsSubScaffold(
        title = editor.camera.displayName,
        onBack = onBack,
        modifier = modifier,
        bottomBar = {
            SaveBar(
                canSave = editor.changed,
                canDiscard = editor.changed,
                saving = state.saving,
                message = null,
                error = state.saveError,
                onSave = onSave,
                onDiscard = onDiscard,
            )
        },
    ) {
        SettingsSection(title = "Profiles", icon = Icons.Filled.Videocam) {
            for (mode in listOf("day", "night")) {
                SettingsRow(
                    title = "${choiceLabel(mode)} Profile",
                    value = state.profileName(mode, editor.profileId(mode)),
                    enabled = !state.saving,
                    onClick = { editing = mode },
                )
                SettingsDivider()
            }
            SettingsRow(
                title = "In Use Now",
                subtitle = switchingNote(stored.source),
                value = choiceLabel(editor.active),
                enabled = !state.saving,
                onClick = if (editor.manual) ({ editing = "active" }) else null,
            )
        }
        Note("When a camera switches between day and night is set in the web dashboard.")
    }
}

/** What makes a camera change between its Day and Night profile. */
private fun switchingNote(source: String): String = when (source) {
    "solar" -> "Switches at sunrise and sunset."
    "schedule" -> "Switches on a schedule."
    "onvif" -> "Follows the camera's own night mode."
    else -> "Switched by hand: it stays on this one until you change it."
}

private fun CameraProfile.usage(): String = listOfNotNull(
    "Built-in".takeIf { builtin },
    if (usedBy.isEmpty()) "Not used by any camera" else "Used by ${usedBy.joinToString()}",
).joinToString(" · ")

@Composable
private fun ProfileEditorPage(
    editor: ProfileEditor,
    defaults: JsonObject,
    saving: Boolean,
    deleting: Boolean,
    error: String?,
    onBack: () -> Unit,
    onName: (String) -> Unit,
    onField: (SettingField, JsonPrimitive?) -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onSave: () -> Unit,
    onDiscard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val profile = editor.profile
    var confirmDelete by remember { mutableStateOf(false) }
    if (confirmDelete) {
        DeleteDialog(profile, onDelete = onDelete, onDismiss = { confirmDelete = false })
    }
    SettingsSubScaffold(
        title = if (editor.isNew) "New ${choiceLabel(profile.mode)} Profile" else profile.name,
        onBack = onBack,
        modifier = modifier,
        actions = {
            if (!editor.isNew) {
                IconButton(onClick = onDuplicate, enabled = !saving) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = "Duplicate Profile")
                }
            }
            if (editor.canDelete) {
                IconButton(onClick = { confirmDelete = true }, enabled = !saving) {
                    Icon(Icons.Filled.Delete, contentDescription = "Delete Profile")
                }
            }
        },
        bottomBar = {
            if (!editor.readOnly) {
                SaveBar(
                    canSave = editor.canSave,
                    canDiscard = editor.changed,
                    saving = saving,
                    message = null,
                    error = error,
                    onSave = onSave,
                    onDiscard = onDiscard,
                    saveLabel = if (editor.isNew) "Create Profile" else "Save Changes",
                    savingLabel = if (deleting) "Deleting…" else "Saving…",
                )
            }
        },
    ) {
        if (editor.readOnly) {
            Note("Built-in profiles can't be changed. Duplicate this one to make your own version.")
        } else {
            OutlinedTextField(
                state = rememberSyncedTextFieldState(editor.name, onName),
                enabled = !saving,
                label = { Text("Name") },
                inputTransformation = InputTransformation.maxLengthTrim(MAX_PROFILE_NAME),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Words,
                    imeAction = ImeAction.Done,
                ),
                lineLimits = TextFieldLineLimits.SingleLine,
                modifier = Modifier.fillMaxWidth(),
            )
            if (profile.usedBy.isNotEmpty()) {
                Note("Saving updates every camera that uses this profile: ${profile.usedBy.joinToString()}.")
            }
        }
        for (section in profileSections) {
            SettingsSection(title = section.title, icon = section.icon) {
                section.fields.forEachIndexed { index, field ->
                    if (index > 0) SettingsDivider()
                    ProfileFieldRow(
                        field = field,
                        settings = editor.settings,
                        defaults = defaults,
                        enabled = !saving,
                        onChange = if (editor.readOnly) null else { value -> onField(field, value) },
                    )
                }
            }
        }
    }
}

/** Asks before deleting [profile], or says which cameras still use it: the server refuses until none does. */
@Composable
private fun DeleteDialog(profile: CameraProfile, onDelete: () -> Unit, onDismiss: () -> Unit) {
    val inUse = profile.usedBy.isNotEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (inUse) "Profile in use" else "Delete ${profile.name}?") },
        text = {
            Text(
                if (inUse) {
                    "${profile.name} is used by ${profile.usedBy.joinToString()}. " +
                        "Choose another profile there first, under Cameras."
                } else {
                    "No camera uses this profile. Deleting it can't be undone."
                },
            )
        },
        confirmButton = {
            if (inUse) {
                TextButton(onClick = onDismiss) { Text("OK") }
            } else {
                TextButton(onClick = {
                    onDismiss()
                    onDelete()
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            }
        },
        dismissButton = {
            if (!inUse) TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

/** A setting's value, or the server's own when the profile leaves it alone. A null [onChange] only shows it. */
@Composable
private fun ProfileFieldRow(
    field: SettingField,
    settings: JsonObject,
    defaults: JsonObject,
    enabled: Boolean,
    onChange: ((JsonPrimitive?) -> Unit)?,
) {
    val value = settings[field.key]
    var editing by remember { mutableStateOf(false) }
    if (editing && onChange != null) {
        val options = when (field.kind) {
            FieldKind.BOOLEAN -> listOf("true" to "Enabled", "false" to "Disabled")
            FieldKind.CHOICE -> field.choices.map { it to choiceLabel(it) }
            else -> null
        }
        if (options != null) {
            SelectionDialog(
                title = field.label,
                options = listOf("" to field.globalDefault(defaults)) + options,
                selectedKey = field.display(value),
                onSelect = { key ->
                    onChange(
                        when {
                            key.isEmpty() -> null
                            field.kind == FieldKind.BOOLEAN -> JsonPrimitive(key == "true")
                            else -> JsonPrimitive(key)
                        },
                    )
                },
                onDismiss = { editing = false },
            )
        } else {
            ValueDialog(
                field = field,
                current = field.display(value),
                onSet = { onChange(JsonPrimitive(it)) },
                onUseDefault = { onChange(null) },
                onDismiss = { editing = false },
            )
        }
    }
    SettingsRow(
        title = field.label,
        subtitle = listOfNotNull(
            field.globalDefault(defaults).takeIf { value == null },
            inactiveReason(field, settings, defaults),
        ).joinToString("\n").ifEmpty { null },
        value = value?.let(field::profileValue),
        enabled = enabled,
        onClick = if (onChange == null) null else ({ editing = true }),
    )
}

@Composable
private fun Note(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 4.dp),
    )
}
