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
    val startingPull: Boolean = false,
    val pullError: String? = null,
    /** Whether a download ran while this page was open, so its end is news. */
    val pulled: Boolean = false,
    /** The name of the vision model being deleted. */
    val deleting: String? = null,
    /** The name of a vision model that could not be updated or deleted, and why. */
    val modelError: Pair<String, String>? = null,
    val checkingModels: Boolean = false,
    /** Whether a look for updates was asked for and done, and why the last one failed. */
    val modelsChecked: Boolean = false,
    val modelCheckError: String? = null,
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
) {
    val modelsBusy: Boolean get() = startingPull || deleting != null || ollama?.pull?.running == true
}

private fun AiChecksUiState.withOllama(status: OllamaStatus) = copy(ollama = status, pulled = pulled || status.pull.running)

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
            refreshOllama()
            // As the web page does; the server remembers the answer for some hours. Left out if it fails.
            if (_state.value.ollama?.reachable == true) {
                repository.checkOllamaUpdates(force = false).onSuccess { ollama -> _state.update { it.withOllama(ollama) } }
            }
        }
    }

    /** A failed look is left for the next one. */
    suspend fun refreshOllama() {
        repository.ollamaStatus().onSuccess { ollama -> _state.update { it.withOllama(ollama) } }
    }

    fun pullModel(name: String) {
        if (_state.value.modelsBusy) return
        _state.update { it.copy(startingPull = true, pullError = null, modelError = null, pulled = false) }
        viewModelScope.launch {
            repository.pullOllamaModel(name)
                // A small one can be done already.
                .onSuccess { ollama -> _state.update { it.withOllama(ollama).copy(startingPull = false, pulled = true) } }
                .onFailure { cause -> _state.update { it.copy(startingPull = false, pullError = cause.reason()) } }
        }
    }

    fun updateModel(name: String) {
        if (_state.value.modelsBusy) return
        _state.update { it.copy(startingPull = true, pullError = null, modelError = null, pulled = false) }
        viewModelScope.launch {
            repository.updateOllamaModel(name)
                .onSuccess { ollama -> _state.update { it.withOllama(ollama).copy(startingPull = false, pulled = true) } }
                .onFailure { cause -> _state.update { it.copy(startingPull = false, modelError = name to "Couldn't update it. ${cause.reason()}") } }
        }
    }

    fun deleteModel(name: String) {
        if (_state.value.modelsBusy) return
        _state.update { it.copy(deleting = name, modelError = null) }
        viewModelScope.launch {
            val result = repository.deleteOllamaModel(name)
            // It may be gone although the answer never came.
            val ollama = result.getOrNull() ?: repository.ollamaStatus().getOrNull()
            val gone = result.isSuccess || (ollama?.reachable == true && ollama.models.none { it.name == name })
            _state.update { state ->
                val read = if (ollama != null) state.withOllama(ollama) else state
                read.copy(
                    deleting = null,
                    modelError = if (gone) null else name to "Couldn't delete it. ${result.exceptionOrNull()?.reason().orEmpty()}",
                    // It would say a model that is gone was downloaded.
                    pulled = read.pulled && !(gone && read.ollama?.pull?.model?.let(::tagged) == tagged(name)),
                )
            }
        }
    }

    fun checkModelUpdates() {
        if (_state.value.checkingModels) return
        _state.update { it.copy(checkingModels = true, modelCheckError = null) }
        viewModelScope.launch {
            repository.checkOllamaUpdates(force = true)
                .onSuccess { ollama -> _state.update { it.withOllama(ollama).copy(checkingModels = false, modelsChecked = true) } }
                .onFailure { cause -> _state.update { it.copy(checkingModels = false, modelCheckError = cause.reason()) } }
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
