package com.daygle.aicamera.ui.alerts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.daygle.aicamera.data.AiVerify
import com.daygle.aicamera.data.AlertConfig
import com.daygle.aicamera.data.AlertSource
import com.daygle.aicamera.data.AlertTarget
import com.daygle.aicamera.data.CameraRepository
import com.daygle.aicamera.data.RecipientChannel
import com.daygle.aicamera.data.displayTargets
import com.daygle.aicamera.data.serverErrorDetail
import com.daygle.aicamera.data.withAddedSchedule
import com.daygle.aicamera.data.withAiVerify
import com.daygle.aicamera.data.withoutSchedule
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
    /** The alerts as the server has them, and as edited here. */
    val stored: AlertConfig? = null,
    val config: AlertConfig? = stored,
    /** Why the vision model's last request failed, when it did. */
    val modelError: String? = null,
    /** Channels the server can't send any alert on. */
    val undeliverable: Set<RecipientChannel> = emptySet(),
    val saving: Boolean = false,
    val message: String? = null,
) {
    val targets: List<AlertTarget> by lazy { config?.let(::displayTargets).orEmpty() }

    /** Which parts of the config have changes to save. Set back as it was, an alert has none. */
    val changed: Set<AlertSource> by lazy {
        val before = stored?.let(::displayTargets).orEmpty().groupBy { it.source }
        val after = targets.groupBy { it.source }
        after.keys.filterTo(mutableSetOf()) { source ->
            val (was, now) = before[source].orEmpty() to after[source].orEmpty()
            was.size != now.size || was.zip(now).any { (a, b) -> !b.sameAs(a) }
        }
    }

    val dirty: Boolean get() = changed.isNotEmpty()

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

    /** With the alert [key] as [change] makes it. */
    fun withTarget(key: String, change: (AlertTarget) -> AlertTarget): AlertsUiState =
        edit(key) { config, target -> config.with(change(target)) }

    fun withVerify(verify: AiVerify): AlertsUiState =
        copy(config = config?.let { it.copy(cameras = withAiVerify(it.cameras, verify)) }, message = null)

    /** Give the object of the schedule [key] another one. */
    fun withAddedSchedule(key: String, now: Long): AlertsUiState =
        edit(key) { config, target -> config.copy(cameras = withAddedSchedule(config.cameras, target, now)) }

    fun withoutSchedule(key: String): AlertsUiState =
        edit(key) { config, target -> config.copy(cameras = withoutSchedule(config.cameras, target)) }

    private fun edit(key: String, change: (AlertConfig, AlertTarget) -> AlertConfig): AlertsUiState {
        val target = targets.firstOrNull { it.key == key } ?: return this
        return copy(config = config?.let { change(it, target) }, message = null)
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
                            AlertsUiState(loading = false, stored = config)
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

    fun onAddSchedule(key: String) = _state.update { it.withAddedSchedule(key, System.currentTimeMillis()) }

    fun onRemoveSchedule(key: String) = _state.update { it.withoutSchedule(key) }

    /** Send the parts of the config that were edited to the server. */
    fun save() {
        val s = _state.value
        val config = s.config ?: return
        if (s.saving || !s.dirty) return
        _state.update { it.copy(saving = true, message = null) }
        viewModelScope.launch {
            repository.saveAlertConfig(
                config.cameras.takeIf { AlertSource.CAMERAS in s.changed },
                config.faceRules.takeIf { AlertSource.FACE_RULES in s.changed },
                config.cameraOffline?.takeIf { AlertSource.CAMERA_OFFLINE in s.changed },
            )
                .onSuccess {
                    _state.update { it.copy(saving = false, stored = config, message = "Alerts saved.") }
                }
                .onFailure { error ->
                    _state.update { it.copy(saving = false, message = serverErrorDetail(error) ?: "Couldn't save the alerts.") }
                }
        }
    }
}
