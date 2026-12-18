package com.daygle.aicamera.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.daygle.aicamera.data.ServerSettingsGroup
import com.daygle.aicamera.ui.components.SettingsSection
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Admin-only editor for runtime server options. Connection credentials live on
 * the separate Server Details screen. Values are fetched from the server,
 * never guessed or persisted as device-specific defaults.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerSettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ServerSettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("Server Settings", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (state.loading) {
                CircularProgressIndicator()
            }
            state.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { viewModel.clearError(); viewModel.reload() }) { Text("Retry / Reload") }
            }
            state.message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            if (!state.loading && state.recording.isNotEmpty()) {
                SettingsSection(title = "Recording & Retention", icon = Icons.Filled.Videocam) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        NumberField("Pre-event buffer (seconds)", state.recording, "pre_event_seconds", 0..300, viewModel::markInvalid) {
                            viewModel.setInt(ServerSettingsGroup.RECORDING, "pre_event_seconds", it)
                        }
                        NumberField("Post-event buffer (seconds)", state.recording, "post_event_seconds", 0..300, viewModel::markInvalid) {
                            viewModel.setInt(ServerSettingsGroup.RECORDING, "post_event_seconds", it)
                        }
                        NumberField("Retention (days)", state.recording, "retention_days", 1..3650, viewModel::markInvalid) {
                            viewModel.setInt(ServerSettingsGroup.RECORDING, "retention_days", it)
                        }
                        NumberField("Maximum storage (GB)", state.recording, "max_storage_gb", 1..100000, viewModel::markInvalid) {
                            viewModel.setInt(ServerSettingsGroup.RECORDING, "max_storage_gb", it)
                        }
                        BooleanField("Automatic cleanup", state.recording, "auto_purge_enabled") {
                            viewModel.setBoolean(ServerSettingsGroup.RECORDING, "auto_purge_enabled", it)
                        }
                        Text("Recording changes may restart capture services.", style = MaterialTheme.typography.bodySmall)
                        SaveGroup("Save Recording", state.saving, ServerSettingsGroup.RECORDING) {
                            viewModel.save(ServerSettingsGroup.RECORDING)
                        }
                    }
                }
                SettingsSection(title = "Live Detection", icon = Icons.Filled.Settings) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        NumberField("Snapshot refresh (ms)", state.live, "snapshot_refresh_ms", 150..5000, viewModel::markInvalid) {
                            viewModel.setInt(ServerSettingsGroup.LIVE, "snapshot_refresh_ms", it)
                        }
                        NumberField("Detection status refresh (ms)", state.live, "detection_status_refresh_ms", 100..15000, viewModel::markInvalid) {
                            viewModel.setInt(ServerSettingsGroup.LIVE, "detection_status_refresh_ms", it)
                        }
                        BooleanField("Background detection", state.live, "background_detection_enabled") {
                            viewModel.setBoolean(ServerSettingsGroup.LIVE, "background_detection_enabled", it)
                        }
                        BooleanField("Adaptive detection cadence", state.live, "adaptive_detection_enabled") {
                            viewModel.setBoolean(ServerSettingsGroup.LIVE, "adaptive_detection_enabled", it)
                        }
                        SaveGroup("Save Live Settings", state.saving, ServerSettingsGroup.LIVE) {
                            viewModel.save(ServerSettingsGroup.LIVE)
                        }
                    }
                }
                SettingsSection(title = "GPU Temperature Alerts", icon = Icons.Filled.Thermostat) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        NumberField("Warning threshold (°C)", state.system, "gpu_temp_warn_c", 30..120, viewModel::markInvalid) {
                            viewModel.setInt(ServerSettingsGroup.GPU, "gpu_temp_warn_c", it)
                        }
                        NumberField("Critical threshold (°C)", state.system, "gpu_temp_critical_c", 40..150, viewModel::markInvalid) {
                            viewModel.setInt(ServerSettingsGroup.GPU, "gpu_temp_critical_c", it)
                        }
                        SaveGroup("Save GPU Settings", state.saving, ServerSettingsGroup.GPU) {
                            viewModel.save(ServerSettingsGroup.GPU)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NumberField(
    label: String,
    data: JsonObject,
    key: String,
    allowed: IntRange,
    onValidityChange: (String, Boolean) -> Unit,
    onChange: (String) -> Unit,
) {
    val serverValue = data[key]?.jsonPrimitive?.intOrNull?.toString().orEmpty()
    // Remember the draft so typing/deleting a digit does not reset the cursor.
    var draft by remember(key) { mutableStateOf(serverValue) }
    LaunchedEffect(serverValue) { draft = serverValue }
    OutlinedTextField(
        value = draft,
        onValueChange = { next ->
            if (next.isEmpty() || next.toIntOrNull() != null) {
                draft = next
                onValidityChange(key, next.toIntOrNull()?.let { it !in allowed } ?: true)
                next.toIntOrNull()?.let { onChange(next) }
            }
        },
        label = { Text(label) },
        isError = draft.toIntOrNull()?.let { it !in allowed } ?: true,
        supportingText = { Text("Allowed: ${allowed.first}–${allowed.last}") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun BooleanField(label: String, data: JsonObject, key: String, onChange: (Boolean) -> Unit) {
    androidx.compose.foundation.layout.Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = data[key]?.jsonPrimitive?.booleanOrNull ?: false, onCheckedChange = onChange)
    }
}

@Composable
private fun SaveGroup(label: String, saving: ServerSettingsGroup?, group: ServerSettingsGroup, onSave: () -> Unit) {
    Button(
        onClick = onSave,
        enabled = saving == null,
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (saving == group) CircularProgressIndicator(strokeWidth = 2.dp)
        else Text(label)
    }
}
