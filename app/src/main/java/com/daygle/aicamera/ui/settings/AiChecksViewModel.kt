package com.daygle.aicamera.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.daygle.aicamera.data.CameraRepository
import com.daygle.aicamera.data.model.AiCheckStats
import com.daygle.aicamera.data.model.AiTestResult
import com.daygle.aicamera.data.model.DescribePastStatus
import com.daygle.aicamera.data.model.FalsePositiveStats
import com.daygle.aicamera.data.model.OllamaStatus
import com.daygle.aicamera.data.serverErrorDetail
import com.daygle.aicamera.ui.friendlyMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import java.util.Locale
import javax.inject.Inject

data class AiChecksUiState(
    val stats: AiCheckStats? = null,
    val statsError: String? = null,
    /** Null until known, and when the server has none. */
    val ollama: OllamaStatus? = null,
    val testing: Boolean = false,
    val test: AiTestResult? = null,
    val testError: String? = null,
    val past: DescribePastStatus = DescribePastStatus(),
    val startingPast: Boolean = false,
    val pastError: String? = null,
    val falsePositives: FalsePositiveStats? = null,
    val falsePositivesError: String? = null,
    val purging: Boolean = false,
    /** How the last purge went. */
    val purged: String? = null,
)

/** What the vision model is doing, and the jobs an administrator can give it. Its settings are in [ServerSettingsViewModel]. */
@HiltViewModel
class AiChecksViewModel @Inject constructor(
    private val repository: CameraRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(AiChecksUiState())
    val state: StateFlow<AiChecksUiState> = _state.asStateFlow()

    fun loadModel() {
        loadStats()
        viewModelScope.launch { refreshPast() }
        viewModelScope.launch {
            repository.ollamaStatus().onSuccess { ollama -> _state.update { it.copy(ollama = ollama) } }
        }
    }

    private fun loadStats() {
        viewModelScope.launch {
            repository.aiCheckStats()
                .onSuccess { stats -> _state.update { it.copy(stats = stats, statsError = null) } }
                .onFailure { cause -> _state.update { it.copy(statsError = cause.reason()) } }
        }
    }

    /** Ask the model about the latest event, with unsaved [changes] to its settings. */
    fun test(changes: JsonObject) {
        if (_state.value.testing) return
        _state.update { it.copy(testing = true, test = null, testError = null) }
        viewModelScope.launch {
            repository.testAiChecks(changes)
                .onSuccess { result -> _state.update { it.copy(testing = false, test = result) } }
                .onFailure { cause -> _state.update { it.copy(testing = false, testError = cause.reason()) } }
            loadStats()
        }
    }

    fun describePast(hours: Int) {
        if (_state.value.startingPast || _state.value.past.running) return
        _state.update { it.copy(startingPast = true, pastError = null) }
        viewModelScope.launch {
            repository.describePast(hours)
                .onSuccess { past -> _state.update { it.copy(startingPast = false, past = past) } }
                .onFailure { cause -> _state.update { it.copy(startingPast = false, pastError = cause.reason()) } }
        }
    }

    /** A failed look is left for the next one. */
    suspend fun refreshPast() {
        repository.describePastStatus().onSuccess { past -> _state.update { it.copy(past = past) } }
    }

    fun loadFalsePositives() {
        viewModelScope.launch {
            repository.falsePositiveStats()
                .onSuccess { stats -> _state.update { it.copy(falsePositives = stats, falsePositivesError = null) } }
                .onFailure { cause -> _state.update { it.copy(falsePositivesError = cause.reason()) } }
        }
    }

    fun purge() {
        if (_state.value.purging) return
        _state.update { it.copy(purging = true, purged = null) }
        viewModelScope.launch {
            val outcome = repository.purgeFalsePositives().fold(
                { "Deleted ${counted(it.recordings, "recording")} and ${counted(it.events, "event")}." },
                { "Couldn't purge. ${it.reason()}" },
            )
            _state.update { it.copy(purging = false, purged = outcome) }
            loadFalsePositives()
        }
    }

    /** The server writes some of its reasons without a capital. */
    private fun Throwable.reason(): String =
        serverErrorDetail(this)?.replaceFirstChar { it.uppercase(Locale.ROOT) } ?: friendlyMessage()
}
