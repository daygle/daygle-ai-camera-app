package com.daygle.aicamera.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.daygle.aicamera.data.CameraRepository
import com.daygle.aicamera.data.ServerSettingsGroup
import com.daygle.aicamera.ui.friendlyMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import javax.inject.Inject

/** Only fields supported by the matching server endpoints are editable here. */
data class ServerSettingsUiState(
    val loading: Boolean = true,
    val saving: ServerSettingsGroup? = null,
    val error: String? = null,
    val message: String? = null,
    val recording: JsonObject = JsonObject(emptyMap()),
    val live: JsonObject = JsonObject(emptyMap()),
    val system: JsonObject = JsonObject(emptyMap()),
    val invalidFields: Set<String> = emptySet(),
) {
    val ready: Boolean get() = !loading
}

@HiltViewModel
class ServerSettingsViewModel @Inject constructor(
    private val repository: CameraRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(ServerSettingsUiState())
    val state: StateFlow<ServerSettingsUiState> = _state.asStateFlow()

    init { reload() }

    fun reload() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null, message = null) }
            repository.editableServerSettings()
                .onSuccess { all ->
                    _state.update {
                        it.copy(
                            loading = false,
                            recording = all["recording"] as? JsonObject ?: JsonObject(emptyMap()),
                            live = all["live"] as? JsonObject ?: JsonObject(emptyMap()),
                            system = all["system"] as? JsonObject ?: JsonObject(emptyMap()),
                        )
                    }
                }
                .onFailure { error -> _state.update { it.copy(loading = false, error = error.friendlyMessage()) } }
        }
    }

    fun setInt(group: ServerSettingsGroup, key: String, raw: String) {
        // Keep only valid integers locally. Invalid edits are retained in the TextField,
        // not sent to the server (where the validator will reject them).
        val number = raw.toIntOrNull() ?: return
        _state.update { state ->
            val current = state.copy(invalidFields = state.invalidFields - key, error = null)
            when (group) {
                ServerSettingsGroup.RECORDING -> current.copy(recording = current.recording.withField(key, JsonPrimitive(number)), message = null)
                ServerSettingsGroup.LIVE -> current.copy(live = current.live.withField(key, JsonPrimitive(number)), message = null)
                ServerSettingsGroup.GPU -> current.copy(system = current.system.withField(key, JsonPrimitive(number)), message = null)
            }
        }
    }

    fun markInvalid(key: String, invalid: Boolean) {
        _state.update { it.copy(invalidFields = if (invalid) it.invalidFields + key else it.invalidFields - key) }
    }

    fun setBoolean(group: ServerSettingsGroup, key: String, checked: Boolean) {
        _state.update { state ->
            when (group) {
                ServerSettingsGroup.RECORDING -> state.copy(recording = state.recording.withField(key, JsonPrimitive(checked)), message = null)
                ServerSettingsGroup.LIVE -> state.copy(live = state.live.withField(key, JsonPrimitive(checked)), message = null)
                ServerSettingsGroup.GPU -> state
            }
        }
    }

    fun save(group: ServerSettingsGroup) {
        val snapshot = _state.value
        if (snapshot.loading || snapshot.saving != null) return
        if (snapshot.invalidFields.any { key -> key in when (group) {
            ServerSettingsGroup.RECORDING -> setOf("pre_event_seconds", "post_event_seconds", "retention_days", "max_storage_gb")
            ServerSettingsGroup.LIVE -> setOf("snapshot_refresh_ms", "detection_status_refresh_ms")
            ServerSettingsGroup.GPU -> setOf("gpu_temp_warn_c", "gpu_temp_critical_c")
        } }) {
            _state.update { it.copy(error = "Correct the highlighted values before saving.") }
            return
        }
        val body = when (group) {
            ServerSettingsGroup.RECORDING -> snapshot.recording
            ServerSettingsGroup.LIVE -> snapshot.live
            ServerSettingsGroup.GPU -> snapshot.system
        }
        val keys = when (group) {
            ServerSettingsGroup.RECORDING -> setOf("pre_event_seconds", "post_event_seconds", "retention_days", "max_storage_gb", "auto_purge_enabled")
            ServerSettingsGroup.LIVE -> setOf("snapshot_refresh_ms", "detection_status_refresh_ms", "background_detection_enabled", "adaptive_detection_enabled")
            ServerSettingsGroup.GPU -> setOf("gpu_temp_warn_c", "gpu_temp_critical_c")
        }
        // Send only the fields this editor knows about. The server merges partial
        // payloads with its effective config, preserving newer/unknown fields.
        val payload = JsonObject(body.filterKeys { it in keys })
        val validation = validateServerSettings(group, payload)
        if (validation != null) {
            _state.update { it.copy(message = null, error = validation) }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(saving = group, error = null, message = null) }
            repository.updateServerSettings(group, payload)
                .onSuccess {
                    _state.update { it.copy(saving = null, message = "${group.label} saved.") }
                    // Server-side validation is authoritative; refresh normalized values.
                    reloadAfterSave()
                }
                .onFailure { cause -> _state.update { it.copy(saving = null, error = cause.friendlyMessage()) } }
        }
    }

    private suspend fun reloadAfterSave() {
        repository.editableServerSettings().onSuccess { all ->
            _state.update { it.copy(
                recording = all["recording"] as? JsonObject ?: it.recording,
                live = all["live"] as? JsonObject ?: it.live,
                system = all["system"] as? JsonObject ?: it.system,
            ) }
        }
    }

    fun clearError() { _state.update { it.copy(error = null) } }
}

internal val ServerSettingsGroup.label: String get() = when (this) {
    ServerSettingsGroup.RECORDING -> "Recording settings"
    ServerSettingsGroup.LIVE -> "Live settings"
    ServerSettingsGroup.GPU -> "GPU thresholds"
}

private fun JsonObject.withField(key: String, value: JsonPrimitive): JsonObject =
    JsonObject(this + (key to value))

/** Mirror the ranges from daygle-ai-camera/app/payload_validators.py. */
internal fun validateServerSettings(group: ServerSettingsGroup, fields: JsonObject): String? {
    val bounds = when (group) {
        ServerSettingsGroup.RECORDING -> mapOf(
            "pre_event_seconds" to (0..300), "post_event_seconds" to (0..300),
            "retention_days" to (1..3650), "max_storage_gb" to (1..100000),
        )
        ServerSettingsGroup.LIVE -> mapOf(
            "snapshot_refresh_ms" to (150..5000), "detection_status_refresh_ms" to (100..15000),
        )
        ServerSettingsGroup.GPU -> mapOf(
            "gpu_temp_warn_c" to (30..120), "gpu_temp_critical_c" to (40..150),
        )
    }
    for ((key, range) in bounds) {
        val value = (fields[key] as? JsonPrimitive)?.intOrNull ?: return "Missing or invalid ${key.replace('_', ' ')}."
        if (value !in range) return "${key.replace('_', ' ')} must be between ${range.first} and ${range.last}."
    }
    if (group == ServerSettingsGroup.GPU) {
        val warn = fields["gpu_temp_warn_c"]?.jsonPrimitive?.intOrNull ?: return "Missing GPU warning temperature."
        val critical = fields["gpu_temp_critical_c"]?.jsonPrimitive?.intOrNull ?: return "Missing GPU critical temperature."
        if (critical <= warn) return "GPU critical temperature must be above warning temperature."
    }
    return null
}
