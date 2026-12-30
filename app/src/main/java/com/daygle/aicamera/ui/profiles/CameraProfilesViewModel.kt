package com.daygle.aicamera.ui.profiles

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.daygle.aicamera.data.CameraRepository
import com.daygle.aicamera.data.model.CameraProfile
import com.daygle.aicamera.data.model.CameraProfileRequest
import com.daygle.aicamera.data.model.ProfiledCamera
import com.daygle.aicamera.data.model.SunTimes
import com.daygle.aicamera.data.serverErrorDetail
import com.daygle.aicamera.ui.friendlyMessage
import com.daygle.aicamera.ui.settings.SettingField
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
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

    /** The user's own, stored profile. The server also refuses while a camera uses it. */
    val canDelete: Boolean get() = !isNew && !profile.builtin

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
        val copyName = profile.shortName.take(MAX_PROFILE_NAME - COPY_SUFFIX.length) + COPY_SUFFIX
        return ProfileEditor(
            // Still based on the stored settings, so unsaved edits count as changes in the copy too.
            profile = CameraProfile(id = "", name = copyName, mode = profile.mode, settings = profile.settings),
            isNew = true,
            settings = settings,
        )
    }

    companion object {
        private const val COPY_SUFFIX = " Copy"

        fun new(mode: String) = ProfileEditor(CameraProfile(id = "", name = "", mode = mode), isNew = true)
    }
}

/** How the server ends its built-in names, e.g. "Balanced (Day)". */
private val MODE_SUFFIX = Regex("""\s*\((Day|Night)\)$""")

/** The name without the mode, for where the mode is already shown. */
internal val CameraProfile.shortName: String get() = name.replace(MODE_SUFFIX, "")

/** The server's id for a mode with no profile: every setting follows Live Performance. */
internal fun globalDefaultId(mode: String) = "global-default-$mode"

internal data class CameraProfilesUiState(
    val loading: Boolean = true,
    /** Why the list could not be read. */
    val error: String? = null,
    val profiles: List<CameraProfile> = emptyList(),
    val cameras: List<ProfiledCamera> = emptyList(),
    /** The server's Live Performance settings, which a profile falls back to. */
    val defaults: JsonObject = JsonObject(emptyMap()),
    val editor: ProfileEditor? = null,
    val cameraEditor: CameraChoiceEditor? = null,
    /** Today's sunrise and sunset where [cameraEditor] is, once known. */
    val sunTimes: SunTimes? = null,
    /** Why they could not be worked out. */
    val sunError: String? = null,
    /** A save or delete is in flight. */
    val saving: Boolean = false,
    val deleting: Boolean = false,
    val saveError: String? = null,
    val message: String? = null,
) {
    /** One mode's profiles as on the web page: the user's own first, then the built-in ones. */
    fun profiles(mode: String): List<CameraProfile> = profiles.filter { it.mode == mode }
        .sortedWith(compareBy<CameraProfile> { it.builtin }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })

    /**
     * What a camera can use for [mode]: the server's own settings, then the
     * profiles. A camera with settings of its own ([storedId] names no
     * profile) can also keep those.
     */
    fun choices(mode: String, storedId: String?): List<Pair<String?, String>> {
        val named = listOf(globalDefaultId(mode) to "Global Default") + profiles(mode).map { it.id to it.shortName }
        return if (named.any { it.first == storedId }) named else listOf(storedId to CUSTOM) + named
    }

    /** The name of the profile [id] a camera uses for [mode]. */
    fun profileName(mode: String, id: String?): String =
        choices(mode, id).first { it.first == id }.second

    /** The camera page closed with [saved], as the server stored it, in the list. */
    fun saved(saved: ProfiledCamera): CameraProfilesUiState = copy(
        cameras = cameras.map { if (it.id == saved.id) saved else it },
        cameraEditor = null,
        saving = false,
        saveError = null,
        // The server checks every half minute which profile an automatic camera should use.
        message = if (saved.source == "manual") {
            "${saved.displayName} saved."
        } else {
            "${saved.displayName} saved. It can take up to a minute to switch."
        },
    )

    /** The editor closed with [saved], as the server stored it, in the list. */
    fun saved(saved: CameraProfile, isNew: Boolean): CameraProfilesUiState = copy(
        profiles = profiles.filter { it.id != saved.id } + saved,
        editor = null,
        saving = false,
        saveError = null,
        message = when {
            isNew -> "${saved.name} created. Choose it for a camera under Cameras."
            saved.usedBy.isEmpty() -> "${saved.name} saved."
            else -> "${saved.name} saved and applied to ${saved.usedBy.joinToString()}."
        },
    )

    /** The editor closed with [profile] gone from the list. */
    fun deleted(profile: CameraProfile): CameraProfilesUiState = copy(
        profiles = profiles.filter { it.id != profile.id },
        editor = null,
        saving = false,
        deleting = false,
        saveError = null,
        message = "${profile.name} deleted.",
    )

    private companion object {
        /** As the web dashboard calls it. */
        const val CUSTOM = "Custom (This Camera Only)"
    }
}

/**
 * Admins only: the Day and Night profiles cameras choose from, as on the web
 * Settings > Camera Profiles tab. Saving one updates every camera that uses it. Also
 * chooses which of them each camera uses, and what switches it between day and night.
 */
@HiltViewModel
class CameraProfilesViewModel @Inject constructor(
    private val repository: CameraRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(CameraProfilesUiState())
    internal val state: StateFlow<CameraProfilesUiState> = _state.asStateFlow()

    private var sunJob: Job? = null

    init {
        load()
    }

    fun load() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val (profiles, cameras, server) = coroutineScope {
                val cameras = async { repository.profiledCameras() }
                val server = async { repository.editableServerSettings() }
                Triple(repository.cameraProfiles(), cameras.await(), server.await())
            }
            // Optional: without them the editor just cannot name the values it falls back to.
            val defaults = server.getOrNull()?.get("live") as? JsonObject
            _state.update { state ->
                val failure = profiles.exceptionOrNull() ?: cameras.exceptionOrNull()
                if (failure != null) {
                    state.copy(loading = false, error = profilesErrorMessage(failure))
                } else {
                    state.copy(
                        loading = false,
                        profiles = profiles.getOrThrow(),
                        cameras = cameras.getOrThrow(),
                        defaults = defaults ?: state.defaults,
                    )
                }
            }
        }
    }

    fun open(profile: CameraProfile) = edit { ProfileEditor(profile) }

    fun create(mode: String) = edit { ProfileEditor.new(mode) }

    fun duplicate() = edit { it?.duplicate() }

    fun openCamera(camera: ProfiledCamera) = editCamera { CameraChoiceEditor(camera) }

    fun chooseSource(source: String) = editCamera { it?.copy(source = source) }

    fun chooseStart(mode: String, time: String) = editCamera { it?.withStart(mode, time) }

    fun chooseTimezone(timezone: String) = editCamera { it?.copy(timezone = timezone) }

    internal fun chooseLocation(location: Coordinates) = editCamera { it?.copy(location = location) }

    fun chooseProfile(mode: String, id: String?) = editCamera { it?.withProfile(mode, id) }

    fun chooseActive(mode: String) = editCamera { it?.copy(active = mode) }

    fun close() {
        edit { null }
        editCamera { null }
    }

    fun setName(name: String) = edit { it?.copy(name = name) }

    internal fun setField(field: SettingField, value: JsonPrimitive?) = edit { it?.withField(field, value) }

    fun discard() {
        edit { it?.copy(name = it.profile.name, settings = it.profile.settings) }
        editCamera { it?.let { editor -> CameraChoiceEditor(editor.camera) } }
    }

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

    fun delete() {
        val editor = _state.value.editor ?: return
        if (_state.value.saving || !editor.canDelete) return
        _state.update { it.copy(saving = true, deleting = true, saveError = null) }
        viewModelScope.launch {
            val result = repository.deleteCameraProfile(editor.profile.id)
            _state.update { state ->
                result.fold(
                    { state.deleted(editor.profile) },
                    {
                        state.copy(
                            saving = false,
                            deleting = false,
                            saveError = serverErrorDetail(it) ?: it.friendlyMessage(),
                        )
                    },
                )
            }
        }
    }

    fun saveCamera() {
        val editor = _state.value.cameraEditor ?: return
        if (_state.value.saving || !editor.canSave) return
        _state.update { it.copy(saving = true, saveError = null) }
        viewModelScope.launch {
            val result = repository.saveProfiledCamera(editor.camera.id, editor.changes())
            _state.update { state ->
                result.fold(
                    { state.saved(it) },
                    { state.copy(saving = false, saveError = serverErrorDetail(it) ?: it.friendlyMessage()) },
                )
            }
            // Which cameras use each profile has changed; the list keeps the old names if this fails.
            if (result.isSuccess) {
                repository.cameraProfiles().onSuccess { profiles -> _state.update { it.copy(profiles = profiles) } }
            }
        }
    }

    private fun editCamera(change: (CameraChoiceEditor?) -> CameraChoiceEditor?) {
        val before = _state.value.cameraEditor?.sunQuery()
        _state.update {
            if (it.saving) it else it.copy(cameraEditor = change(it.cameraEditor), saveError = null)
        }
        val editor = _state.value.cameraEditor
        if (editor?.sunQuery() != before) loadSunTimes(editor)
    }

    /** What the sunrise and sunset shown depend on. Null when they are not used. */
    private fun CameraChoiceEditor.sunQuery(): Triple<String, Coordinates, String>? =
        location?.takeIf { source == "solar" }?.let { Triple(camera.id, it, timezone) }

    /** Shows what a location and timezone come to before they are saved, so that a wrong one stands out. */
    private fun loadSunTimes(editor: CameraChoiceEditor?) {
        sunJob?.cancel()
        _state.update { it.copy(sunTimes = null, sunError = null) }
        val (cameraId, place, timezone) = editor?.sunQuery() ?: return
        sunJob = viewModelScope.launch {
            val result = repository.sunTimes(cameraId, place.latitude, place.longitude, timezone)
            _state.update { state ->
                result.fold(
                    { state.copy(sunTimes = it) },
                    { state.copy(sunError = serverErrorDetail(it) ?: it.friendlyMessage()) },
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
