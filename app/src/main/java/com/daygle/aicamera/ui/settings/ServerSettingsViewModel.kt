package com.daygle.aicamera.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.daygle.aicamera.data.CameraRepository
import com.daygle.aicamera.data.ServerSettingsGroup
import com.daygle.aicamera.ui.friendlyMessage
import dagger.hilt.android.lifecycle.HiltViewModel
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

/** Server values are kept separate from drafts, including incomplete numbers. */
data class ServerSettingsUiState(
    val loading: Boolean = true,
    val saving: ServerSettingsGroup? = null,
    val error: String? = null,
    val message: String? = null,
    val server: JsonObject = JsonObject(emptyMap()),
    val drafts: Map<String, JsonPrimitive> = emptyMap(),
) {
    private fun baseline(group: ServerSettingsGroup): JsonObject =
        server[group.section] as? JsonObject ?: JsonObject(emptyMap())

    fun values(group: ServerSettingsGroup): JsonObject =
        JsonObject(baseline(group) + drafts.filterKeys { it in group.editableKeys })

    internal fun payload(group: ServerSettingsGroup): JsonObject =
        JsonObject(values(group).filterKeys { it in group.editableKeys }.mapValues { (key, value) ->
            if (key in group.numericKeys) {
                (value as? JsonPrimitive)?.intOrNull?.let { JsonPrimitive(it) } ?: value
            } else {
                value
            }
        })

    internal fun reloaded(all: JsonObject): ServerSettingsUiState =
        copy(loading = false, server = all, drafts = emptyMap(), error = null, message = null)

    internal fun saved(
        group: ServerSettingsGroup,
        submitted: ServerSettingsUiState,
        payload: JsonObject,
        refreshed: JsonObject?,
    ): ServerSettingsUiState {
        // Only refresh the saved section. The response may also contain other
        // sections, but it must not reset their unsaved drafts.
        val normalized = refreshed?.get(group.section) as? JsonObject
        val baseline = JsonObject(baseline(group) + payload + normalized.orEmpty())
        return copy(
            saving = null,
            server = JsonObject(server + (group.section to baseline)),
            drafts = drafts.filter { (key, current) ->
                key !in payload || current != submitted.drafts[key]
            },
            message = "${group.label} saved.",
        )
    }
}

@HiltViewModel
class ServerSettingsViewModel @Inject constructor(
    private val repository: CameraRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(ServerSettingsUiState())
    val state: StateFlow<ServerSettingsUiState> = _state.asStateFlow()

    init { reload() }

    fun reload() {
        if (_state.value.saving != null) return
        _state.update { it.copy(loading = true, error = null, message = null) }
        viewModelScope.launch {
            repository.editableServerSettings()
                .onSuccess { all -> _state.update { it.reloaded(all) } }
                .onFailure { cause -> _state.update { it.copy(loading = false, error = cause.friendlyMessage()) } }
        }
    }

    fun setNumber(key: String, raw: String) = setDraft(key, JsonPrimitive(raw))

    fun setBoolean(key: String, checked: Boolean) = setDraft(key, JsonPrimitive(checked))

    private fun setDraft(key: String, value: JsonPrimitive) {
        _state.update { it.copy(drafts = it.drafts + (key to value), error = null, message = null) }
    }

    fun save(group: ServerSettingsGroup) {
        val snapshot = _state.value
        if (snapshot.loading || snapshot.saving != null) return
        val payload = snapshot.payload(group)
        val validation = validateServerSettings(group, payload)
        if (validation != null) {
            _state.update { it.copy(message = null, error = validation) }
            return
        }
        _state.update { it.copy(saving = group, error = null, message = null) }
        viewModelScope.launch {
            repository.updateServerSettings(group, payload)
                .onSuccess {
                    // Keep the save in flight through normalization so two
                    // saves cannot reconcile responses out of order.
                    val refreshed = repository.editableServerSettings().getOrNull()
                    _state.update { it.saved(group, snapshot, payload, refreshed) }
                }
                .onFailure { cause -> _state.update { it.copy(saving = null, error = cause.friendlyMessage()) } }
        }
    }
}

private val ServerSettingsGroup.section: String get() = when (this) {
    ServerSettingsGroup.RECORDING -> "recording"
    ServerSettingsGroup.LIVE -> "live"
    ServerSettingsGroup.GPU -> "system"
}

private val ServerSettingsGroup.numericKeys: Set<String> get() = when (this) {
    ServerSettingsGroup.RECORDING -> setOf("pre_event_seconds", "post_event_seconds", "retention_days", "max_storage_gb")
    ServerSettingsGroup.LIVE -> setOf("snapshot_refresh_ms", "detection_status_refresh_ms")
    ServerSettingsGroup.GPU -> setOf("gpu_temp_warn_c", "gpu_temp_critical_c")
}

private val ServerSettingsGroup.editableKeys: Set<String> get() = numericKeys + when (this) {
    ServerSettingsGroup.RECORDING -> setOf("auto_purge_enabled")
    ServerSettingsGroup.LIVE -> setOf("background_detection_enabled", "adaptive_detection_enabled")
    ServerSettingsGroup.GPU -> emptySet()
}

internal val ServerSettingsGroup.label: String get() = when (this) {
    ServerSettingsGroup.RECORDING -> "Recording settings"
    ServerSettingsGroup.LIVE -> "Live settings"
    ServerSettingsGroup.GPU -> "GPU thresholds"
}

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
