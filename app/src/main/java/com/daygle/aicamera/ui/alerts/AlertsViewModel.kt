package com.daygle.aicamera.ui.alerts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.daygle.aicamera.data.AiVerify
import com.daygle.aicamera.data.AlertConfig
import com.daygle.aicamera.data.AlertSource
import com.daygle.aicamera.data.AlertTarget
import com.daygle.aicamera.data.CameraRepository
import com.daygle.aicamera.data.RecipientChannel
import com.daygle.aicamera.data.alertTargets
import com.daygle.aicamera.data.displayTargets
import com.daygle.aicamera.data.serverErrorDetail
import com.daygle.aicamera.data.withAiVerify
import com.daygle.aicamera.data.withAlert
import com.daygle.aicamera.data.withOfflineAlert
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AlertsUiState(
    val loading: Boolean = true,
    /** The signed-in account isn't an admin: the server won't share alerts. */
    val notAdmin: Boolean = false,
    val error: String? = null,
    val config: AlertConfig? = null,
    val targets: List<AlertTarget> = emptyList(),
    /** Keys of alerts changed, AI Verify aside, since the last load or save. */
    val edited: Set<String> = emptySet(),
    /** Paths of object rules whose AI Verify changed since the last load or save. */
    val verifyEdited: Set<List<Any>> = emptySet(),
    /** Why the vision model's last request failed, when it did. */
    val modelError: String? = null,
    /** Channels the server can't send any alert on. */
    val undeliverable: Set<RecipientChannel> = emptySet(),
    val saving: Boolean = false,
    val message: String? = null,
) {
    val dirty: Boolean get() = edited.isNotEmpty() || verifyEdited.isNotEmpty()

    /** Shown while an alert relies on a model that isn't answering. */
    val verifyWarning: String?
        get() = modelError?.takeIf { targets.any { target -> target.verify?.on == true } }
            ?.let { "The vision model is failing ($it), so alerts with AI Verify on are sent unchecked. See Settings > Server Settings > AI Checking & Descriptions." }

    /** Shown while an alert is on for a channel the server sends nothing on. */
    val deliveryWarnings: List<String>
        get() = RecipientChannel.entries.filter { channel -> channel in undeliverable && targets.any { it.isOn(channel) } }.map { channel ->
            val (name, sent) = if (channel == RecipientChannel.EMAIL) "Email" to "emailed" else "Push" to "pushed"
            "$name delivery is off or not set up on the server, so no alert is $sent. See Settings > Server Settings > $name Delivery."
        }

    /** With the alert [key] as [change] makes it; back as it was stored, there is nothing to save. */
    fun withTarget(key: String, change: (AlertTarget) -> AlertTarget): AlertsUiState {
        val changed = change(targets.firstOrNull { it.key == key } ?: return this)
        val stored = config?.let(::displayTargets)?.firstOrNull { it.key == key }
        return copy(
            targets = targets.map { if (it.key == key) changed else it },
            edited = if (stored != null && changed.sameAs(stored)) edited - key else edited + key,
            message = null,
        )
    }

    fun withVerify(verify: AiVerify): AlertsUiState {
        val stored = config?.let { alertTargets(it.cameras, it.faceRules) }.orEmpty().firstNotNullOfOrNull { target -> target.verify?.takeIf { it.path == verify.path } }
        return copy(
            targets = targets.map { if (it.verify?.path == verify.path) it.copy(verify = verify) else it },
            verifyEdited = if (verify == stored) verifyEdited - setOf(verify.path) else verifyEdited + setOf(verify.path),
            message = null,
        )
    }
}

@HiltViewModel
class AlertsViewModel @Inject constructor(
    private val repository: CameraRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(AlertsUiState())
    val state: StateFlow<AlertsUiState> = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        _state.update { it.copy(loading = true, error = null, message = null) }
        viewModelScope.launch {
            repository.alertConfig()
                .onSuccess { config ->
                    _state.update {
                        if (config == null) {
                            AlertsUiState(loading = false, notAdmin = true)
                        } else {
                            AlertsUiState(loading = false, config = config, targets = displayTargets(config))
                        }
                    }
                    if (config != null) {
                        loadModelHealth()
                        // Only warns too.
                        repository.undeliverableChannels().onSuccess { channels -> _state.update { it.copy(undeliverable = channels) } }
                    }
                }
                .onFailure { error ->
                    _state.update { it.copy(loading = false, error = serverErrorDetail(error) ?: "Couldn't load alerts from the server.") }
                }
        }
    }

    /** Only warns, so a server that can't say is left out. */
    private suspend fun loadModelHealth() {
        repository.aiCheckStats().onSuccess { stats ->
            val failing = stats.health.takeIf { it.state == "error" }
            _state.update { it.copy(modelError = failing?.let { health -> health.lastError ?: "no reason given" }) }
        }
    }

    fun onRecipient(key: String, channel: RecipientChannel, value: String, checked: Boolean) = _state.update { s ->
        s.withTarget(key) { target ->
            val current = target.recipients(channel)
            val next = if (checked) (current + value).distinct() else current - value
            if (channel == RecipientChannel.EMAIL) target.copy(email = next) else target.copy(push = next)
        }
    }

    /** Turn emails or pushes of an alert on or off. */
    fun onChannel(key: String, channel: RecipientChannel, on: Boolean) = _state.update { s ->
        s.withTarget(key) { it.withChannel(channel, on) }
    }

    /** Set when an alert is sent; null for whenever it goes off. */
    fun onWindow(key: String, times: Pair<String, String>?) = _state.update { s -> s.withTarget(key) { it.withWindow(times) } }

    fun onCooldown(key: String, seconds: Double) = _state.update { s -> s.withTarget(key) { it.copy(cooldown = seconds) } }

    /** Every schedule of the rule [verify] is on changes with it. */
    fun onVerify(verify: AiVerify) = _state.update { it.withVerify(verify) }

    /** Write the edited alerts into the configs and send them to the server. */
    fun save() {
        val s = _state.value
        val config = s.config ?: return
        if (s.saving || !s.dirty) return
        var cameras = config.cameras
        var faceRules = config.faceRules
        var cameraOffline = config.cameraOffline
        var camerasChanged = false
        var faceRulesChanged = false
        var cameraOfflineChanged = false
        for (target in s.targets.filter { it.key in s.edited }) {
            when (target.source) {
                AlertSource.CAMERAS -> {
                    cameras = withAlert(cameras, target)
                    camerasChanged = true
                }
                AlertSource.FACE_RULES -> {
                    faceRules = withAlert(faceRules, target)
                    faceRulesChanged = true
                }
                AlertSource.CAMERA_OFFLINE -> {
                    cameraOffline = cameraOffline?.let { withOfflineAlert(it, target) }
                    cameraOfflineChanged = true
                }
            }
        }
        for (verify in s.targets.mapNotNull { it.verify }.distinct().filter { it.path in s.verifyEdited }) {
            cameras = withAiVerify(cameras, verify)
            camerasChanged = true
        }
        _state.update { it.copy(saving = true, message = null) }
        viewModelScope.launch {
            repository.saveAlertConfig(
                cameras.takeIf { camerasChanged },
                faceRules.takeIf { faceRulesChanged },
                cameraOffline?.takeIf { cameraOfflineChanged },
            )
                .onSuccess {
                    val saved = config.copy(cameras = cameras, faceRules = faceRules, cameraOffline = cameraOffline)
                    _state.update { it.copy(saving = false, config = saved, edited = emptySet(), verifyEdited = emptySet(), message = "Alerts saved.") }
                }
                .onFailure { error ->
                    _state.update { it.copy(saving = false, message = serverErrorDetail(error) ?: "Couldn't save the alerts.") }
                }
        }
    }
}
