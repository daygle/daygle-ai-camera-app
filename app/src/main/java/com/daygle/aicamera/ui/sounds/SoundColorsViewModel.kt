package com.daygle.aicamera.ui.sounds

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.daygle.aicamera.data.CameraRepository
import com.daygle.aicamera.data.model.SoundClass
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

internal data class SoundColorsUiState(
    val loading: Boolean = true,
    /** Why the colours could not be read. */
    val error: String? = null,
    val classes: List<SoundClass> = emptyList(),
    /** `#rrggbb` by sound, for those that don't have the default colour. */
    val colors: Map<String, String> = emptyMap(),
    /** The sound whose colour is being saved. */
    val saving: String? = null,
    val saveError: String? = null,
)

/** Admins only: the colour of each sound on the server's web pages. Each is saved as it is chosen. */
@HiltViewModel
class SoundColorsViewModel @Inject constructor(
    private val repository: CameraRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(SoundColorsUiState())
    internal val state: StateFlow<SoundColorsUiState> = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        _state.update { it.copy(loading = true, error = null, saveError = null) }
        viewModelScope.launch {
            val classes = repository.soundClasses()
            val colors = repository.labelColors()
            val failure = classes.exceptionOrNull() ?: colors.exceptionOrNull()
            _state.update {
                it.copy(
                    loading = false,
                    error = failure?.let(::soundsErrorMessage),
                    classes = classes.getOrDefault(it.classes),
                    colors = colors.getOrDefault(it.colors),
                )
            }
        }
    }

    /** Give [sound] a `#rrggbb` [color], or the default one for null. */
    fun setColor(sound: String, color: String?) {
        val state = _state.value
        if (state.saving != null || state.colors[sound] == color) return
        _state.update { it.copy(saving = sound, saveError = null) }
        viewModelScope.launch {
            val result = repository.saveLabelColor(sound, color)
            _state.update {
                it.copy(
                    saving = null,
                    colors = result.getOrDefault(it.colors),
                    saveError = result.exceptionOrNull()?.let(::soundsErrorMessage),
                )
            }
        }
    }
}
