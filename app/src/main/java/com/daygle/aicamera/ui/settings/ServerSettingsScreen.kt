package com.daygle.aicamera.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.daygle.aicamera.data.ServerSettingsGroup
import com.daygle.aicamera.data.model.AiModel
import com.daygle.aicamera.ui.components.SettingsCard
import com.daygle.aicamera.ui.components.SettingsCategoryRow
import com.daygle.aicamera.ui.components.SettingsDivider
import com.daygle.aicamera.ui.components.SettingsRow
import com.daygle.aicamera.ui.components.SettingsSection
import com.daygle.aicamera.ui.components.SettingsSwitchRow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * Admins only: the connected server's own settings. Lists the groups as the
 * Settings page lists its categories; each opens its settings as rows, and
 * edits are kept until they are saved together.
 */
@Composable
fun ServerSettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ServerSettingsViewModel = hiltViewModel(),
    aiChecks: AiChecksViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val ai by aiChecks.state.collectAsStateWithLifecycle()
    var selectedName by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = ServerSettingsGroup.entries.firstOrNull { it.name == selectedName }
    var confirmation by remember { mutableStateOf<String?>(null) }
    val busy = state.loading || state.saving != null
    val back: () -> Unit = {
        if (selected != null) {
            if (!busy) selectedName = null
        } else if (state.drafts.isNotEmpty()) {
            confirmation = "leave"
        } else {
            onBack()
        }
    }
    BackHandler(enabled = selected != null || state.drafts.isNotEmpty(), onBack = back)

    // Each page keeps its own scroll position.
    key(selectedName) {
        if (selected == null) {
            ServerSettingsList(
                state = state,
                onBack = back,
                onOpen = {
                    viewModel.clearStatus()
                    selectedName = it.name
                },
                onReload = { if (state.drafts.isEmpty()) viewModel.reload() else confirmation = "reload" },
                modifier = modifier,
            )
        } else {
            ServerSettingsGroupPage(
                group = selected,
                state = state,
                onBack = back,
                onChange = { field, value -> viewModel.setDraft(selected, field.key, value) },
                onChooseModel = { field, model -> viewModel.chooseModel(field.key, model) },
                visionModels = visionModels(state, ai.ollama),
                header = {
                    when (selected) {
                        ServerSettingsGroup.BACKUP -> BackupStatusSection(state, viewModel::runBackup, viewModel::refreshBackupStatus)
                        ServerSettingsGroup.AI_CHECKS -> AiChecksStatusSection(state, aiChecks, ai)
                        ServerSettingsGroup.FALSE_POSITIVES -> FalsePositiveStatusSection(state, aiChecks, ai)
                        else -> Unit
                    }
                },
                footer = {
                    when (selected) {
                        ServerSettingsGroup.AI -> {
                            CameraModelsSection(state, viewModel)
                            InstalledModelsSection(state, viewModel)
                            DownloadModelsSection(state, viewModel)
                        }
                        ServerSettingsGroup.AI_CHECKS -> {
                            InstalledVisionModelsSection(state, aiChecks, ai)
                            DownloadVisionModelSection(state, aiChecks, ai)
                            DescribePastSection(state, aiChecks, ai)
                        }
                        else -> Unit
                    }
                },
                onSave = { if (saveWarning(selected, state.values(selected)) != null) confirmation = "save" else viewModel.save(selected) },
                onDiscard = { viewModel.discard(selected) },
                modifier = modifier,
            )
        }
    }

    confirmation?.let { action ->
        AlertDialog(
            onDismissRequest = { confirmation = null },
            title = { Text(if (action == "save") "Save changes?" else "Discard unsaved changes?") },
            text = { Text(if (action == "save") selected?.let { saveWarning(it, state.values(it)) }.orEmpty() else "Your unsaved settings will be lost.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmation = null
                    when (action) {
                        "save" -> selected?.let(viewModel::save)
                        "reload" -> viewModel.reload()
                        "leave" -> onBack()
                    }
                }) { Text(if (action == "save") "Save" else "Discard") }
            },
            dismissButton = { TextButton(onClick = { confirmation = null }) { Text("Cancel") } },
        )
    }
}

/** The groups of settings, laid out as the app's own Settings page. */
@Composable
internal fun ServerSettingsList(
    state: ServerSettingsUiState,
    onBack: () -> Unit,
    onOpen: (ServerSettingsGroup) -> Unit,
    onReload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    var browserError by remember { mutableStateOf(false) }
    SettingsSubScaffold(
        title = "Server Settings",
        onBack = onBack,
        modifier = modifier,
        actions = {
            IconButton(onClick = onReload, enabled = !state.loading) {
                Icon(Icons.Filled.Refresh, contentDescription = "Reload Settings")
            }
        },
    ) {
        if (state.loading) {
            Loading()
        } else if (state.server.isEmpty()) {
            Text(
                state.error ?: "Could not read the server's settings.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 32.dp),
            )
            OutlinedButton(onClick = onReload, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Try Again") }
        } else {
            // A reload that failed; the settings read before it are still listed.
            state.error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            SettingsCard {
                ServerSettingsGroup.entries.forEachIndexed { index, group ->
                    if (index > 0) SettingsDivider()
                    SettingsCategoryRow(
                        icon = group.icon,
                        title = group.label,
                        subtitle = when {
                            !state.available(group) -> state.unavailable[group] ?: "Not available on this server."
                            state.dirty(group) -> "Unsaved changes"
                            else -> group.subtitle
                        },
                        enabled = state.available(group),
                        onClick = { onOpen(group) },
                    )
                }
            }
            state.dashboardUrl?.let { url ->
                SettingsCard {
                    SettingsCategoryRow(
                        icon = Icons.Filled.OpenInBrowser,
                        title = "Web Dashboard",
                        subtitle = if (browserError) "Could not open the browser." else "Adding cameras, users, restoring backups and server updates",
                        onClick = { browserError = runCatching { uriHandler.openUri(url) }.isFailure },
                    )
                }
            }
        }
    }
}

/**
 * One group's settings as rows, with the save bar the Alerts page has.
 * [header] and [footer] go above and below them, once they are loaded.
 */
@Composable
internal fun ServerSettingsGroupPage(
    group: ServerSettingsGroup,
    state: ServerSettingsUiState,
    onBack: () -> Unit,
    onChange: (SettingField, JsonPrimitive) -> Unit,
    onChooseModel: (SettingField, AiModel) -> Unit,
    visionModels: List<AiModel>,
    header: @Composable () -> Unit,
    footer: @Composable () -> Unit,
    onSave: () -> Unit,
    onDiscard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val saving = state.saving != null
    SettingsSubScaffold(
        title = group.label,
        onBack = onBack,
        modifier = modifier,
        bottomBar = {
            SaveBar(
                canSave = state.dirty(group),
                canDiscard = state.dirty(group),
                saving = saving,
                message = state.message,
                error = state.error,
                onSave = onSave,
                onDiscard = onDiscard,
            )
        },
    ) {
        if (state.loading) {
            Loading()
            return@SettingsSubScaffold
        }
        val data = state.values(group)
        val status = statusRows(group, state.baseline(group))
        if (status.isNotEmpty()) {
            SettingsSection(title = "Status", icon = Icons.Filled.Info) {
                Rows(status) { (title, value) -> SettingsRow(title = title, value = value) }
            }
        }
        header()
        for (section in group.sections) {
            val fields = section.fields.filter { shown(group, it, data) }
            if (fields.isEmpty()) continue
            SettingsSection(title = section.title, icon = section.icon) {
                Rows(fields) { field ->
                    val fixedSize = if (group == ServerSettingsGroup.AI && field.key == "input_size") fixedInputSize(state) else null
                    val models = modelFamily(group, field)?.let { family -> state.installedModels.filter { it.family == family } }
                    if (group == ServerSettingsGroup.AI_CHECKS && field.key == VISION_MODEL && visionModels.isNotEmpty()) {
                        val choose = { model: AiModel -> onChange(field, JsonPrimitive(model.path)) }
                        ModelRow(field, data[field.key], visionModels, !saving, choose, "Enter a Name…") { onChange(field, it) }
                    } else if (field.key in CAMERA_LISTS) {
                        CameraListRow(field, data[field.key], state.cameras, !saving) { onChange(field, it) }
                    } else if (!models.isNullOrEmpty()) {
                        ModelRow(field, data[field.key], models, !saving, { onChooseModel(field, it) }) { onChange(field, it) }
                    } else if (group == ServerSettingsGroup.BACKUP && field.key == BACKUP_DRIVE) {
                        val contents = (data["contents"] as? JsonPrimitive)?.content.orEmpty()
                        BackupDriveRow(field, data[field.key], contents, state) { onChange(field, it) }
                    } else if (fixedSize != null) {
                        SettingsRow(title = field.label, subtitle = "Set by the model.", value = "$fixedSize ${field.unit}")
                    } else {
                        SettingFieldRow(field, data[field.key], !saving) { onChange(field, it) }
                    }
                }
            }
        }
        footer()
    }
}

@Composable
private fun ColumnScope.Loading() {
    CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).padding(top = 32.dp))
}

@Composable
private fun <T> Rows(items: List<T>, row: @Composable (T) -> Unit) {
    items.forEachIndexed { index, item ->
        if (index > 0) SettingsDivider()
        row(item)
    }
}

/** The bar under a page whose edits are saved together: the last outcome, Discard and Save. */
@Composable
internal fun SaveBar(
    canSave: Boolean,
    canDiscard: Boolean,
    saving: Boolean,
    message: String?,
    error: String?,
    onSave: () -> Unit,
    onDiscard: () -> Unit,
    saveLabel: String = "Save Changes",
    savingLabel: String = "Saving…",
) {
    // Opaque, so the settings don't show through as they scroll under the bar.
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 3.dp) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (error != null) {
                Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            } else if (message != null) {
                Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (canDiscard && !saving) TextButton(onClick = onDiscard) { Text("Discard") }
                Button(onClick = onSave, enabled = canSave && !saving, modifier = Modifier.weight(1f)) {
                    Text(if (saving) savingLabel else saveLabel)
                }
            }
        }
    }
}

/**
 * Whether the page lists [field]: the day only matters for a weekly backup, and
 * settings the server did not send are not invented, except credentials (never sent back) and the AI tuning ones the
 * server leaves out until they are set.
 */
private fun shown(group: ServerSettingsGroup, field: SettingField, data: JsonObject): Boolean =
    if (group == ServerSettingsGroup.BACKUP && field.key == BACKUP_WEEKDAY) {
        field.key in data && (data["frequency"] as? JsonPrimitive)?.content == "weekly"
    } else {
        field.key in data || field.kind == FieldKind.SECRET ||
            (group == ServerSettingsGroup.AI && field.key in OPTIONAL_AI_KEYS)
    }

private val OPTIONAL_AI_KEYS =
    setOf("gpu_mem_limit", "inference_threads", "max_concurrent_inferences", "use_io_binding")

/** What the server reports about the group but does not let the app change. */
internal fun statusRows(group: ServerSettingsGroup, data: JsonObject): List<Pair<String, String>> {
    fun flag(key: String, title: String, yes: String, no: String) =
        (data[key] as? JsonPrimitive)?.booleanOrNull?.let { title to if (it) yes else no }
    fun text(key: String) = (data[key] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
    return when (group) {
        ServerSettingsGroup.STORAGE ->
            listOfNotNull((data["database"] as? JsonPrimitive)?.let { "Database (Read-Only)" to it.content })
        ServerSettingsGroup.TUNNEL -> listOfNotNull(
            flag("configured", "Tunnel Setup", "Configured", "Not Configured"),
            flag("running", "Tunnel", "Running", "Stopped"),
        )
        ServerSettingsGroup.FACE_RECOGNITION -> listOfNotNull(flag("model_loaded", "Model", "Loaded", "Not Loaded"))
        ServerSettingsGroup.AI -> {
            val model = flag("model_loaded", "Model", text("model_name") ?: "Loaded", "Not Loaded")
            // The rest describes the loaded model.
            if (model == null || (data["model_loaded"] as? JsonPrimitive)?.booleanOrNull != true) return listOfNotNull(model)
            val requested = text("precision")
            listOfNotNull(
                model,
                text("model_input_size")?.let { "Resolution" to it },
                text("active_precision")?.let { active ->
                    val fellBack = requested != null && !requested.equals(active, ignoreCase = true)
                    "Precision" to choiceLabel(active) + if (fellBack) " (${choiceLabel(requested)} requested)" else ""
                },
                text("active_device")?.let { "Device" to it },
                ("Close-Ups" to "Tall close-ups lose some detail on this model file. Update it on the web Models page to fix that.")
                    .takeIf { text("update_for_close_ups") == "true" },
            )
        }
        else -> emptyList()
    }
}

/** A model setting as a row: the installed ones to choose from, or any other by [otherLabel]. */
@Composable
private fun ModelRow(
    field: SettingField,
    value: JsonElement?,
    models: List<AiModel>,
    enabled: Boolean,
    onChoose: (AiModel) -> Unit,
    otherLabel: String = "Enter a Path…",
    onEnterPath: (JsonPrimitive) -> Unit,
) {
    var choosing by remember { mutableStateOf(false) }
    var entering by remember { mutableStateOf(false) }
    val path = field.display(value)
    val current = models.firstOrNull { it.path == path }
    if (choosing) {
        SelectionDialog(
            title = field.label,
            options = buildList<Pair<String?, String>> {
                models.forEach { add(it.path to it.label) }
                if (current == null && path.isNotBlank()) add(path to path)
                add(null to otherLabel)
            },
            selectedKey = path,
            onSelect = { chosen ->
                if (chosen == null) entering = true else models.firstOrNull { it.path == chosen }?.let(onChoose)
            },
            onDismiss = { choosing = false },
        )
    }
    if (entering) {
        ValueDialog(field, path, { onEnterPath(JsonPrimitive(it)) }, { entering = false })
    }
    SettingsRow(
        title = field.label,
        subtitle = path.takeIf { current != null && !current.label.startsWith(path) },
        value = current?.label ?: field.summary(value),
        enabled = enabled,
        onClick = { choosing = true },
    )
}

/** A setting as a row: a switch, or its value with a dialog to change it. */
@Composable
private fun SettingFieldRow(
    field: SettingField,
    value: JsonElement?,
    enabled: Boolean,
    onChange: (JsonPrimitive) -> Unit,
) {
    if (field.kind == FieldKind.BOOLEAN) {
        SettingsSwitchRow(
            title = field.label,
            subtitle = if (value == null) "Server Default" else field.help,
            checked = (value as? JsonPrimitive)?.booleanOrNull ?: false,
            enabled = enabled,
            onCheckedChange = { onChange(JsonPrimitive(it)) },
        )
        return
    }

    var editing by remember { mutableStateOf(false) }
    val raw = field.display(value)
    if (editing) {
        when (field.kind) {
            FieldKind.CHOICE -> SelectionDialog(
                title = field.label,
                options = field.choices.map { it to field.labelOf(it) },
                selectedKey = raw,
                onSelect = { onChange(JsonPrimitive(it)) },
                onDismiss = { editing = false },
            )
            FieldKind.TIME -> TimeDialog(field.label, raw, { onChange(JsonPrimitive(it)) }) { editing = false }
            FieldKind.SECRET -> SecretDialog(field, raw, { onChange(JsonPrimitive(it)) }) { editing = false }
            else -> ValueDialog(field, raw, { onChange(JsonPrimitive(it)) }, { editing = false })
        }
    }
    val secret = field.kind == FieldKind.SECRET
    SettingsRow(
        title = field.label,
        subtitle = when {
            secret && raw.isEmpty() -> field.help ?: "Hidden. Tap to replace it."
            field.kind == FieldKind.TIME -> field.help
            else -> null
        },
        value = when {
            secret -> "New value entered".takeIf { raw.isNotEmpty() }
            field.kind == FieldKind.TIME && raw.isNotEmpty() -> clock(raw)
            else -> field.summary(value)
        },
        enabled = enabled,
        onClick = { editing = true },
    )
}

/** Edits a value as text. [onUseDefault], if any, clears it, which reads as [defaultLabel]. */
@Composable
internal fun ValueDialog(
    field: SettingField,
    current: String,
    onSet: (String) -> Unit,
    onDismiss: () -> Unit,
    onUseDefault: (() -> Unit)? = null,
    defaultLabel: String = "Global Default",
) {
    var text by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(current, TextRange(current.length)))
    }
    val valid = field.parse(JsonPrimitive(text.text)) != null
    val submit = {
        if (valid) {
            onSet(text.text.trim())
            onDismiss()
        }
    }
    EditDialog(field.label, valid, submit, onDismiss, onUseDefault, defaultLabel) { focus ->
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            suffix = field.unit?.let { unit -> { Text(unit) } },
            supportingText = field.hint?.let { hint -> { Text(hint) } },
            // An unset value opens blank, which is not a mistake yet.
            isError = !valid && (onUseDefault == null || text.text.isNotEmpty()),
            // Paths and lists can be long; show them whole.
            singleLine = field.kind == FieldKind.INTEGER || field.kind == FieldKind.DECIMAL,
            keyboardOptions = KeyboardOptions(
                keyboardType = when (field.kind) {
                    FieldKind.INTEGER -> KeyboardType.Number
                    FieldKind.DECIMAL -> KeyboardType.Decimal
                    else -> KeyboardType.Uri
                },
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
    }
}

@Composable
private fun SecretDialog(field: SettingField, current: String, onSet: (String) -> Unit, onDismiss: () -> Unit) {
    // Unlike rememberTextFieldState, this does not save a replacement
    // credential into Android's saved-instance-state bundle.
    val fieldState = remember { TextFieldState(current) }
    val submit = {
        onSet(fieldState.text.toString())
        onDismiss()
    }
    EditDialog(field.label, true, submit, onDismiss) { focus ->
        OutlinedSecureTextField(
            state = fieldState,
            textObfuscationMode = TextObfuscationMode.Hidden,
            supportingText = field.hint?.let { hint -> { Text(hint) } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            onKeyboardAction = KeyboardActionHandler { submit() },
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
    }
}

@Composable
internal fun EditDialog(
    title: String,
    canSet: Boolean,
    onSet: () -> Unit,
    onDismiss: () -> Unit,
    onUseDefault: (() -> Unit)? = null,
    defaultLabel: String = "Global Default",
    input: @Composable (FocusRequester) -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { input(focus) },
        confirmButton = { TextButton(onClick = onSet, enabled = canSet) { Text("OK") } },
        dismissButton = {
            if (onUseDefault != null) {
                TextButton(onClick = {
                    onUseDefault()
                    onDismiss()
                }) { Text(defaultLabel) }
            }
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}
