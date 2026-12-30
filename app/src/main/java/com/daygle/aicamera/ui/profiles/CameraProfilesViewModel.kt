package com.daygle.aicamera.ui.profiles

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.daygle.aicamera.data.CameraRepository
import com.daygle.aicamera.data.model.CameraProfile
import com.daygle.aicamera.data.model.CameraProfileRequest
import com.daygle.aicamera.data.serverErrorDetail
import com.daygle.aicamera.ui.friendlyMessage
import com.daygle.aicamera.ui.settings.SettingField
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retrofit2.HttpException
import javax.inject.Inject

/** The server's longest profile name. */
internal const val MAX_PROFILE_NAME = 80

/**
 * The profile that is open. [profile] is what was opened: a stored profile,
 * or the starting point of a new one ([isNew]), which has no id yet.
 */
internal data class ProfileEditor(
    val profile: CameraProfile,
    val isNew: Boolean = false,
    val name: String = profile.name,
    val settings: JsonObject = profile.settings,
) {
    val readOnly: Boolean get() = profile.builtin

    /** Whether closing would lose something. */
    val changed: Boolean get() = !readOnly && (name.trim() != profile.name || settings != profile.settings)

    val canSave: Boolean get() = !readOnly && name.isNotBlank() && (isNew || changed)

    /** Set [field], or with a null [value] let it follow the server's own setting. */
    fun withField(field: SettingField, value: JsonPrimitive?): ProfileEditor {
        if (value == null) return copy(settings = JsonObject(settings - field.key))
        val parsed = field.parse(value) ?: return this
        // Entering the stored value again is no change, however it is written (1 or 1.0).
        val stored = profile.settings[field.key]?.takeIf { field.parse(it) == parsed }
        return copy(settings = JsonObject(settings + (field.key to (stored ?: parsed))))
    }

    /** What to send. Settings this app does not know are kept as the server stored them. */
    fun request() = CameraProfileRequest(name = name.trim(), mode = profile.mode, settings = settings)

    /** A new profile that starts from the settings on screen. */
    fun duplicate(): ProfileEditor {
        val copyName = profile.name.replace(MODE_SUFFIX, "").take(MAX_PROFILE_NAME - COPY_SUFFIX.length) + COPY_SUFFIX
        return ProfileEditor(
            // Still based on the stored settings, so unsaved edits count as changes in the copy too.
            profile = CameraProfile(id = "", name = copyName, mode = profile.mode, settings = profile.settings),
            isNew = true,
            settings = settings,
        )
    }

    companion object {
        private const val COPY_SUFFIX = " Copy"

        /** How the server ends its built-in names, e.g. "Balanced (Day)". */
        private val MODE_SUFFIX = Regex("""\s*\((Day|Night)\)$""")

        fun new(mode: String) = ProfileEditor(CameraProfile(id = "", name = "", mode = mode), isNew = true)
    }
}

internal data class CameraProfilesUiState(
    val loading: Boolean = true,
    /** Why the list could not be read. */
    val error: String? = null,
    val profiles: List<CameraProfile> = emptyList(),
    /** The server's Live Performance settings, which a profile falls back to. */
    val defaults: JsonObject = JsonObject(emptyMap()),
    val editor: ProfileEditor? = null,
    val saving: Boolean = false,
    val saveError: String? = null,
    val message: String? = null,
) {
    /** One mode's profiles as on the web page: the user's own first, then the built-in ones. */
    fun profiles(mode: String): List<CameraProfile> = profiles.filter { it.mode == mode }
        .sortedWith(compareBy<CameraProfile> { it.builtin }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })

    /** The editor closed with [saved], as the server stored it, in the list. */
    fun saved(saved: CameraProfile, isNew: Boolean): CameraProfilesUiState = copy(
        profiles = profiles.filter { it.id != saved.id } + saved,
        editor = null,
        saving = false,
        saveError = null,
        message = when {
            isNew -> "${saved.name} created. Choose it for a camera in the web dashboard."
            saved.usedBy.isEmpty() -> "${saved.name} saved."
            else -> "${saved.name} saved and applied to ${saved.usedBy.joinToString()}."
        },
    )
}

/**
 * Admins only: the Day and Night profiles cameras choose from, as on the web
 * Settings > Camera Profiles tab. Saving one updates every camera that uses it.
 */
@HiltViewModel
class CameraProfilesViewModel @Inject constructor(
    private val repository: CameraRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(CameraProfilesUiState())
    internal val state: StateFlow<CameraProfilesUiState> = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val (profiles, server) = coroutineScope {
                val server = async { repository.editableServerSettings() }
                repository.cameraProfiles() to server.await()
            }
            // Optional: without them the editor just cannot name the values it falls back to.
            val defaults = server.getOrNull()?.get("live") as? JsonObject
            _state.update { state ->
                profiles.fold(
                    { state.copy(loading = false, profiles = it, defaults = defaults ?: state.defaults) },
                    { state.copy(loading = false, error = profilesErrorMessage(it)) },
                )
            }
        }
    }

    fun open(profile: CameraProfile) = edit { ProfileEditor(profile) }

    fun create(mode: String) = edit { ProfileEditor.new(mode) }

    fun duplicate() = edit { it?.duplicate() }

    fun close() = edit { null }

    fun setName(name: String) = edit { it?.copy(name = name) }

    internal fun setField(field: SettingField, value: JsonPrimitive?) = edit { it?.withField(field, value) }

    fun discard() = edit { it?.copy(name = it.profile.name, settings = it.profile.settings) }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    fun save() {
        val editor = _state.value.editor ?: return
        if (_state.value.saving || !editor.canSave) return
        _state.update { it.copy(saving = true, saveError = null) }
        viewModelScope.launch {
            val result = if (editor.isNew) {
                repository.createCameraProfile(editor.request())
            } else {
                repository.updateCameraProfile(editor.profile.id, editor.request())
            }
            _state.update { state ->
                result.fold(
                    { state.saved(it, editor.isNew) },
                    { state.copy(saving = false, saveError = serverErrorDetail(it) ?: it.friendlyMessage()) },
                )
            }
        }
    }

    /** Change what is open. Ignored during a save, which would otherwise lose it. */
    private fun edit(change: (ProfileEditor?) -> ProfileEditor?) = _state.update {
        if (it.saving) it else it.copy(editor = change(it.editor), saveError = null)
    }
}

/** 403: not an admin; 404: a server from before camera profiles. */
internal fun profilesErrorMessage(error: Throwable): String = when ((error as? HttpException)?.code()) {
    403 -> "Only administrators can see camera profiles."
    404 -> "This server doesn't have camera profiles yet. Update the Daygle server."
    else -> serverErrorDetail(error) ?: error.friendlyMessage()
}
