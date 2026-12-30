package com.daygle.aicamera.ui.sounds

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.daygle.aicamera.data.CameraRepository
import com.daygle.aicamera.data.CameraSounds
import com.daygle.aicamera.data.ListeningCamera
import com.daygle.aicamera.data.SoundRule
import com.daygle.aicamera.data.SoundsSave
import com.daygle.aicamera.data.model.SoundClass
import com.daygle.aicamera.data.model.SoundStatus
import com.daygle.aicamera.data.serverErrorDetail
import com.daygle.aicamera.ui.friendlyMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import retrofit2.HttpException
import javax.inject.Inject

/** The camera that is open. [camera] holds its sounds as the server has them, [sounds] as they are on screen. */
internal data class SoundsEditor(
    val camera: ListeningCamera,
    val sounds: CameraSounds = camera.sounds,
) {
    val changed: Boolean get() = sounds != camera.sounds

    /** [sound] listened for or not. Turned off, it keeps its settings, unless it was only just turned on here. */
    fun withSound(sound: SoundClass, on: Boolean): SoundsEditor {
        val rule = sounds.rule(sound.id)
        return copy(
            sounds = when {
                on -> sounds.withRule(rule?.withEnabled(true) ?: SoundRule.new(sound))
                rule == null -> sounds
                camera.sounds.rule(sound.id) == null -> sounds.withoutRule(sound.id)
                else -> sounds.withRule(rule.withEnabled(false))
            },
        )
    }

    fun withRule(sound: String, change: (SoundRule) -> SoundRule): SoundsEditor =
        copy(sounds = sounds.rule(sound)?.let { sounds.withRule(change(it)) } ?: sounds)
}

internal data class CameraSoundsUiState(
    val loading: Boolean = true,
    /** Why the cameras could not be read. */
    val error: String? = null,
    val cameras: List<ListeningCamera> = emptyList(),
    /** Every sound the server can listen for. */
    val classes: List<SoundClass> = emptyList(),
    val editor: SoundsEditor? = null,
    /** How listening goes on the open camera, with its settings as saved; null until known. */
    val status: SoundStatus? = null,
    val saving: Boolean = false,
    val saveError: String? = null,
    /** The save was held back, as the server has a newer version of the same setting. */
    val changedElsewhere: Boolean = false,
    val message: String? = null,
)

/** Admins only: which sounds each camera listens for, as on the web Sounds page. */
@HiltViewModel
class CameraSoundsViewModel @Inject constructor(
    private val repository: CameraRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(CameraSoundsUiState())
    internal val state: StateFlow<CameraSoundsUiState> = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val classes = repository.soundClasses()
            val cameras = repository.listeningCameras()
            val failure = classes.exceptionOrNull() ?: cameras.exceptionOrNull()
            _state.update {
                it.copy(
                    loading = false,
                    error = failure?.let(::soundsErrorMessage),
                    classes = classes.getOrDefault(it.classes),
                    cameras = cameras.getOrDefault(it.cameras),
                )
            }
        }
    }

    fun openCamera(camera: ListeningCamera) {
        _state.update { it.copy(editor = SoundsEditor(camera), saveError = null) }
        loadStatus()
    }

    fun closeCamera() {
        _state.update { it.copy(editor = null, status = null, saveError = null) }
    }

    private fun loadStatus() {
        _state.update { it.copy(status = null) }
        viewModelScope.launch { refreshStatus() }
    }

    /** Only a hint, so left out when it can't be read. */
    suspend fun refreshStatus() {
        val id = _state.value.editor?.camera?.id ?: return
        val status = repository.soundStatus(id).getOrNull()
        _state.update { if (it.editor?.camera?.id == id) it.copy(status = status) else it }
    }

    /** Change what is on screen. Nothing is sent until [save]. */
    internal fun edit(change: (SoundsEditor) -> SoundsEditor) = _state.update { state ->
        if (state.saving) state else state.copy(editor = state.editor?.let(change), saveError = null)
    }

    fun discard() = edit { SoundsEditor(it.camera) }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    fun save() {
        val editor = _state.value.editor ?: return
        if (_state.value.saving || !editor.changed) return
        _state.update { it.copy(saving = true, saveError = null) }
        viewModelScope.launch {
            val result = repository.saveSounds(editor.camera, editor.sounds)
            _state.update { state ->
                val idle = state.copy(saving = false)
                when (val saved = result.getOrNull()) {
                    is SoundsSave.Saved -> idle.withOpen(saved.camera).copy(message = "Sounds saved for ${saved.camera.name}.")
                    SoundsSave.ChangedElsewhere -> idle.copy(changedElsewhere = true)
                    SoundsSave.CameraGone -> idle.copy(saveError = CAMERA_GONE)
                    null -> idle.copy(saveError = soundsErrorMessage(result.exceptionOrNull()!!))
                }
            }
            if (result.getOrNull() is SoundsSave.Saved) loadStatus()
        }
    }

    fun keepEditing() = _state.update { it.copy(changedElsewhere = false) }

    /** Give up the changes on screen for the sounds the server has now. */
    fun loadLatest() {
        val editor = _state.value.editor ?: return
        _state.update { it.copy(changedElsewhere = false, saving = true) }
        viewModelScope.launch {
            val result = repository.listeningCameras()
            _state.update { state ->
                val camera = result.getOrNull()?.firstOrNull { it.id == editor.camera.id }
                val idle = state.copy(saving = false)
                when {
                    camera != null -> idle.withOpen(camera)
                    result.isSuccess -> idle.copy(saveError = CAMERA_GONE)
                    else -> idle.copy(saveError = soundsErrorMessage(result.exceptionOrNull()!!))
                }
            }
            loadStatus()
        }
    }

    private fun CameraSoundsUiState.withOpen(camera: ListeningCamera) =
        copy(editor = SoundsEditor(camera), cameras = cameras.map { if (it.id == camera.id) camera else it })
}

private const val CAMERA_GONE = "This camera is no longer on the server."

internal fun soundsErrorMessage(error: Throwable): String = when ((error as? HttpException)?.code()) {
    403 -> "Only administrators can change camera sounds."
    else -> serverErrorDetail(error) ?: error.friendlyMessage()
}
