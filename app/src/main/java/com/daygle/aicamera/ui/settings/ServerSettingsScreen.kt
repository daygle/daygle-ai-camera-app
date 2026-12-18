package com.daygle.aicamera.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.daygle.aicamera.data.ServerSettingsGroup
import com.daygle.aicamera.ui.components.SettingsSection
import kotlinx.coroutines.flow.collect
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerSettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ServerSettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var selectedName by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = ServerSettingsGroup.entries.firstOrNull { it.name == selectedName }
    var confirmation by remember { mutableStateOf<String?>(null) }
    var browserError by remember { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    val busy = state.loading || state.saving != null
    val back: () -> Unit = {
        if (!busy) {
            if (selected != null) selectedName = null
            else if (state.drafts.isNotEmpty()) confirmation = "leave"
            else onBack()
        }
    }
    BackHandler(enabled = selected != null || state.drafts.isNotEmpty() || busy, onBack = back)
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(selected?.label ?: "Server Settings", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = back, enabled = !busy) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
    ) { padding ->
        key(selectedName) {
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (state.loading) CircularProgressIndicator()
                if (!state.loading && selected == null) {
                    Text("Changes apply to the connected server, not just this device.", style = MaterialTheme.typography.bodyMedium)
                    for (group in ServerSettingsGroup.entries) {
                        OutlinedButton(
                            onClick = { selectedName = group.name },
                            enabled = !busy && state.available(group),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(group.label, fontWeight = FontWeight.SemiBold)
                                if (state.dirty(group)) Text("Unsaved changes", style = MaterialTheme.typography.bodySmall)
                                state.unavailable[group]?.let { Text("Unavailable: $it", style = MaterialTheme.typography.bodySmall) }
                            }
                        }
                    }
                    state.dashboardUrl?.let { url ->
                        SettingsSection(title = "Advanced administration", icon = Icons.Filled.Settings) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Camera profiles, camera configuration, zones, users, model downloads, backups, updates and maintenance are available in the web dashboard.")
                                OutlinedButton(onClick = {
                                    browserError = runCatching { uriHandler.openUri(url) }.isFailure
                                }, modifier = Modifier.fillMaxWidth()) { Text("Open server dashboard") }
                                if (browserError) Text("Could not open the browser.", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                    TextButton(onClick = {
                        if (state.drafts.isEmpty()) viewModel.reload() else confirmation = "reload"
                    }, enabled = !busy) { Text("Reload settings") }
                }
                if (selected != null && !state.loading) {
                    val data = state.values(selected)
                    selected.warning?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (selected == ServerSettingsGroup.STORAGE) data["database"]?.let {
                        Text("Database (read-only): ${(it as? JsonPrimitive)?.content.orEmpty()}")
                    }
                    if (selected == ServerSettingsGroup.TUNNEL) {
                        val configured = (data["configured"] as? JsonPrimitive)?.booleanOrNull
                        val running = (data["running"] as? JsonPrimitive)?.booleanOrNull
                        if (configured != null) Text(if (configured) "Tunnel configured" else "Tunnel not configured")
                        if (running != null) Text(if (running) "Tunnel running" else "Tunnel stopped")
                    }
                    if (selected == ServerSettingsGroup.AI || selected == ServerSettingsGroup.FACE_RECOGNITION) {
                        (data["model_loaded"] as? JsonPrimitive)?.booleanOrNull?.let {
                            Text(if (it) "Model loaded" else "Model not loaded")
                        }
                    }
                    for (section in selected.sections) {
                        SettingsSection(title = section.title, icon = Icons.Filled.Settings) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                for (field in section.fields) {
                                    // Missing settings are not invented or sent to older servers.
                                    // AI tuning keys are legitimately optional in the current server contract.
                                    val optionalAi = selected == ServerSettingsGroup.AI &&
                                        field.key in setOf("gpu_mem_limit", "inference_threads", "max_concurrent_inferences", "use_io_binding")
                                    if (field.key in data || field.kind == FieldKind.SECRET || optionalAi) {
                                        SettingEditor(field, data[field.key], !busy) {
                                            viewModel.setDraft(selected, field.key, it)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Button(onClick = {
                        if (selected.warning != null) confirmation = "save"
                        else viewModel.save(selected)
                    }, enabled = !busy && state.dirty(selected), modifier = Modifier.fillMaxWidth()) {
                        if (state.saving == selected) CircularProgressIndicator(strokeWidth = 2.dp)
                        else Text("Save")
                    }
                    TextButton(onClick = { viewModel.discard(selected) }, enabled = !busy && state.dirty(selected)) {
                        Text("Discard changes")
                    }
                }
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                state.message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            }
        }
    }
    confirmation?.let { action ->
        AlertDialog(
            onDismissRequest = { confirmation = null },
            title = { Text(when (action) { "save" -> "Apply server changes?"; else -> "Discard unsaved changes?" }) },
            text = { Text(if (action == "save") selected?.warning.orEmpty() else "Your unsaved settings will be lost.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmation = null
                    when (action) {
                        "save" -> selected?.let(viewModel::save)
                        "reload" -> viewModel.reload()
                        "leave" -> onBack()
                    }
                }) { Text(if (action == "save") "Apply" else "Discard") }
            },
            dismissButton = { TextButton(onClick = { confirmation = null }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingEditor(field: SettingField, value: JsonElement?, enabled: Boolean, onChange: (JsonPrimitive) -> Unit) {
    val raw = field.display(value)
    when (field.kind) {
        FieldKind.BOOLEAN -> Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.weight(1f)) {
                Text(field.label)
                if (value == null) Text("Server default (not set)", style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = (value as? JsonPrimitive)?.booleanOrNull ?: false,
                onCheckedChange = { onChange(JsonPrimitive(it)) }, enabled = enabled)
        }
        FieldKind.CHOICE -> {
            var expanded by remember { mutableStateOf(false) }
            Column {
                Text(field.label, style = MaterialTheme.typography.labelMedium)
                OutlinedButton(onClick = { expanded = true }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                    Text(raw.ifBlank { "Select…" })
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    for (option in field.choices) {
                        DropdownMenuItem(text = { Text(option) }, onClick = {
                            onChange(JsonPrimitive(option))
                            expanded = false
                        })
                    }
                }
            }
        }
        FieldKind.SECRET -> {
            // Unlike rememberTextFieldState, this does not save a replacement
            // credential into Android's saved-instance-state bundle.
            val secureState = remember { TextFieldState(raw) }
            val currentRaw by rememberUpdatedState(raw)
            val currentOnChange by rememberUpdatedState(onChange)
            LaunchedEffect(raw) {
                if (secureState.text.toString() != raw) {
                    secureState.setTextAndPlaceCursorAtEnd(raw)
                }
            }
            LaunchedEffect(secureState) {
                snapshotFlow { secureState.text.toString() }.collect { text ->
                    if (text != currentRaw) currentOnChange(JsonPrimitive(text))
                }
            }
            OutlinedSecureTextField(
                state = secureState,
                label = { Text(field.label) },
                enabled = enabled,
                textObfuscationMode = TextObfuscationMode.Hidden,
                supportingText = { field.hint?.let { Text(it) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        else -> OutlinedTextField(
            value = raw,
            onValueChange = { onChange(JsonPrimitive(it)) },
            label = { Text(field.label) },
            enabled = enabled,
            singleLine = true,
            isError = value != null && field.parse(value) == null,
            supportingText = { field.hint?.let { Text(it) } },
            keyboardOptions = KeyboardOptions(keyboardType = when (field.kind) {
                FieldKind.INTEGER -> KeyboardType.Number
                FieldKind.DECIMAL -> KeyboardType.Decimal
                else -> KeyboardType.Text
            }),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
