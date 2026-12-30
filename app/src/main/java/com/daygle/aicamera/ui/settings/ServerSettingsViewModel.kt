package com.daygle.aicamera.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.daygle.aicamera.data.CameraRepository
import com.daygle.aicamera.data.ServerSettingsGroup
import com.daygle.aicamera.data.SessionManager
import com.daygle.aicamera.data.model.AiModel
import com.daygle.aicamera.data.model.BackupDrive
import com.daygle.aicamera.data.model.BackupStatus
import com.daygle.aicamera.data.model.Camera
import com.daygle.aicamera.data.model.CameraModel
import com.daygle.aicamera.data.model.CameraModels
import com.daygle.aicamera.data.serverErrorDetail
import com.daygle.aicamera.ui.friendlyMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import javax.inject.Inject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement

internal fun draftKey(group: ServerSettingsGroup, key: String) = "${group.name}:$key"

/** Drafts are scoped to their section, even for repeated keys such as enabled and retention_days. */
data class ServerSettingsUiState(
    val loading: Boolean = true,
    val saving: ServerSettingsGroup? = null,
    val error: String? = null,
    val message: String? = null,
    val server: JsonObject = JsonObject(emptyMap()),
    val drafts: Map<String, JsonPrimitive> = emptyMap(),
    val unavailable: Map<ServerSettingsGroup, String> = emptyMap(),
    val dashboardUrl: String? = null,
    /** Empty until known, and when the server can't list them: a path can still be entered. */
    val installedModels: List<AiModel> = emptyList(),
    /** Every model the server could install, whether or not it has it in some size. */
    val downloadableModels: List<AiModel> = emptyList(),
    val modelDownload: ModelDownload? = null,
    /** The newest version of each model by id; empty until looked for. */
    val latestModels: Map<String, String> = emptyMap(),
    val checkingModels: Boolean = false,
    /** Why the last look for updates failed. */
    val modelCheckError: String? = null,
    /** The path of the model being deleted. */
    val deletingModel: String? = null,
    /** The path of a model that could not be deleted, and why. */
    val deleteModelError: Pair<String, String>? = null,
    /** Null until known, and when the server can't tell. */
    val cameraModels: CameraModels? = null,
    /** The id of the camera whose model is being saved. */
    val savingCameraModel: String? = null,
    /** The id of a camera whose model could not be changed, and why. */
    val cameraModelError: Pair<String, String>? = null,
    /** Null until known. */
    val cameras: List<Camera>? = null,
    /** Null until known. */
    val backupDrives: List<BackupDrive>? = null,
    /** Why the drives could not be listed. */
    val backupDrivesError: String? = null,
    val startingBackup: Boolean = false,
) {
    /** What the server sent, without the edits. */
    internal fun baseline(group: ServerSettingsGroup): JsonObject =
        server[group.section] as? JsonObject ?: JsonObject(emptyMap())

    internal val backupStatus: BackupStatus
        get() = (baseline(ServerSettingsGroup.BACKUP)["status"] as? JsonObject)?.let { status ->
            runCatching { SessionManager.json.decodeFromJsonElement<BackupStatus>(status) }.getOrNull()
        } ?: BackupStatus()

    internal fun withBackupStatus(status: JsonObject): ServerSettingsUiState {
        val group = ServerSettingsGroup.BACKUP
        if (!available(group)) return this
        return copy(server = JsonObject(server + (group.section to JsonObject(baseline(group) + ("status" to status)))))
    }

    fun available(group: ServerSettingsGroup) = group.section in server

    /** Whether [value] differs from the stored one; a blank credential keeps it. */
    internal fun changes(group: ServerSettingsGroup, field: SettingField, value: JsonPrimitive): Boolean {
        if (field.kind == FieldKind.SECRET) return value.content.isNotEmpty()
        val stored = baseline(group)[field.key] ?: return true
        // No list here depends on its order.
        if (field.kind == FieldKind.LIST) return field.entries(value).toSet() != field.entries(stored).toSet()
        return field.parse(value) == null || field.parse(value) != field.parse(stored)
    }

    fun values(group: ServerSettingsGroup): JsonObject = JsonObject(
        baseline(group) + group.fields.mapNotNull { field ->
            drafts[draftKey(group, field.key)]?.let { field.key to it }
        }.toMap(),
    )

    /** Edits [key], or forgets the edit when [value] is the stored one. */
    internal fun drafted(group: ServerSettingsGroup, key: String, value: JsonPrimitive): ServerSettingsUiState {
        val field = group.fields.firstOrNull { it.key == key } ?: return this
        val fullKey = draftKey(group, key)
        return copy(drafts = if (changes(group, field, value)) drafts + (fullKey to value) else drafts - fullKey)
    }

    /**
     * Chooses an installed model for the setting [key]. The detector's input
     * size goes with it, as when the web dashboard switches models.
     */
    internal fun choosing(key: String, model: AiModel): ServerSettingsUiState {
        val group = ServerSettingsGroup.AI
        val chosen = drafted(group, key, JsonPrimitive(model.path))
        return when {
            key != "model_path" -> chosen
            // Back to the stored model, so to its stored size too.
            draftKey(group, key) !in chosen.drafts -> chosen.copy(drafts = chosen.drafts - draftKey(group, "input_size"))
            model.width == null -> chosen
            else -> chosen.drafted(group, "input_size", JsonPrimitive(model.width))
        }
    }

    fun dirty(group: ServerSettingsGroup): Boolean = group.fields.any {
        draftKey(group, it.key) in drafts
    }

    internal fun payload(group: ServerSettingsGroup): JsonObject {
        val values = values(group)
        return JsonObject(group.fields.mapNotNull { field ->
            // Face recognition replaces the persisted object, rather than merging
            // a delta. Always round-trip its complete allowlisted configuration.
            if (group != ServerSettingsGroup.FACE_RECOGNITION &&
                draftKey(group, field.key) !in drafts) return@mapNotNull null
            val value = values[field.key] ?: return@mapNotNull null
            if (field.kind == FieldKind.SECRET && field.display(value).isBlank()) return@mapNotNull null
            field.key to (field.parse(value) ?: value)
        }.toMap())
    }

    internal fun reloaded(all: JsonObject): ServerSettingsUiState =
        copy(loading = false, server = all, drafts = emptyMap(), error = null, message = null)

    internal fun saved(
        group: ServerSettingsGroup,
        submitted: ServerSettingsUiState,
        payload: JsonObject,
        refreshed: JsonObject?,
        reloadFailed: Boolean = false,
    ): ServerSettingsUiState {
        val normalized = refreshed?.get(group.section) as? JsonObject
        // What the server reported before the save may no longer hold, such as the loaded model.
        val fieldKeys = group.fields.map { it.key }.toSet()
        val previous = if (normalized == null) baseline(group) else baseline(group).filterKeys { it in fieldKeys }
        val baseline = sanitizeSettings(group, JsonObject(previous + payload + normalized.orEmpty()))
        return copy(
            saving = null,
            server = JsonObject(server + (group.section to baseline)),
            drafts = drafts.filter { (key, current) ->
                group.fields.none { key == draftKey(group, it.key) } || current != submitted.drafts[key]
            },
            message = if (reloadFailed) null else "${group.label} saved.",
            error = if (reloadFailed) "Settings saved, but the detector could not reload. Check its status on the server." else null,
        )
    }
}

/** Do not retain returned passwords/tokens or other unrelated configuration in UI state. */
internal fun sanitizeSettings(group: ServerSettingsGroup, data: JsonObject): JsonObject {
    val keys = group.fields.filter { it.kind != FieldKind.SECRET }.map { it.key }.toSet()
    val status = when (group) {
        ServerSettingsGroup.TUNNEL -> setOf("configured", "running")
        ServerSettingsGroup.AI -> setOf(
            "model_loaded", "model_name", "model_input_size", "update_for_close_ups", "active_device", "active_precision",
        )
        ServerSettingsGroup.FACE_RECOGNITION -> setOf("model_loaded")
        ServerSettingsGroup.STORAGE -> setOf("database")
        ServerSettingsGroup.BACKUP -> setOf("status")
        else -> emptySet()
    }
    return JsonObject(data.filterKeys { it in keys || it in status }.filterValues { it != JsonNull })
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
        // Apart from the settings, which should not wait while the server looks at files and drives.
        viewModelScope.launch {
            repository.aiModels().onSuccess { models -> _state.update { it.withModels(models) } }
        }
        viewModelScope.launch {
            repository.cameras().onSuccess { cameras -> _state.update { it.copy(cameras = cameras) } }
        }
        viewModelScope.launch {
            repository.backupDrives()
                .onSuccess { drives -> _state.update { it.copy(backupDrives = drives, backupDrivesError = null) } }
                .onFailure { cause -> _state.update { it.copy(backupDrivesError = cause.friendlyMessage()) } }
        }
        viewModelScope.launch {
            repository.editableServerSettings()
                .onSuccess { all ->
                    val sections = mutableMapOf<String, JsonElement>()
                    val unavailable = mutableMapOf<ServerSettingsGroup, String>()
                    for (group in ServerSettingsGroup.entries.filterNot { it.separateRead }) {
                        val section = all[group.section] as? JsonObject
                        if (section != null) sections[group.section] = sanitizeSettings(group, section)
                        else unavailable[group] = "Not available on this server."
                    }
                    val results = coroutineScope {
                        ServerSettingsGroup.entries.filter { it.separateRead }.map { group ->
                            async { group to repository.extendedServerSettings(group) }
                        }.awaitAll()
                    }
                    for ((group, result) in results) {
                        result.onSuccess { sections[group.section] = sanitizeSettings(group, it) }
                            .onFailure { unavailable[group] = it.friendlyMessage() }
                    }
                    _state.update { it.reloaded(JsonObject(sections)).copy(
                        unavailable = unavailable, dashboardUrl = repository.serverDashboardUrl(),
                    ) }
                }
                .onFailure { cause -> _state.update { it.copy(loading = false, error = cause.friendlyMessage()) } }
        }
    }

    fun setDraft(group: ServerSettingsGroup, key: String, value: JsonPrimitive) {
        if (_state.value.loading || _state.value.saving != null) return
        _state.update { it.drafted(group, key, value).copy(error = null, message = null) }
    }

    /** Use an installed model for the AI setting [key]. */
    fun chooseModel(key: String, model: AiModel) {
        if (_state.value.loading || _state.value.saving != null) return
        _state.update { it.choosing(key, model).copy(error = null, message = null) }
    }

    /** Read the models again, for which of them are in use. */
    suspend fun refreshModels() {
        repository.aiModels().onSuccess { models -> _state.update { it.withModels(models) } }
    }

    /** Install a detection model made for [size]. */
    fun downloadModel(model: AiModel, size: String) = install(ModelDownload(model, size))

    /** Make an installed detection model again with the server's newer version. */
    fun updateModel(model: AiModel) {
        install(ModelDownload(model, model.size?.content ?: return, updating = true))
    }

    private fun install(download: ModelDownload) {
        if (_state.value.modelsBusy) return
        _state.update { it.copy(modelDownload = download, deleteModelError = null) }
        viewModelScope.launch {
            val result = if (download.updating) {
                repository.updateAiModel(download.model.id, download.size)
            } else {
                repository.downloadAiModel(download.model.id, download.size)
            }
            result
                .onSuccess { finishDownload(download.copy(error = (it["reload_error"] as? JsonPrimitive)?.contentOrNull)) }
                .onFailure { cause ->
                    val next = if (mayStillBeInstalling(cause)) {
                        download.copy(step = DownloadStep.LOST)
                    } else {
                        download.copy(step = DownloadStep.FAILED, error = serverErrorDetail(cause) ?: cause.friendlyMessage())
                    }
                    _state.update { it.copy(modelDownload = next) }
                }
        }
    }

    /** See whether a download that lost its connection has finished. A failed look is left for the next one. */
    suspend fun refreshLostDownload() {
        val download = _state.value.modelDownload?.takeIf { it.step == DownloadStep.LOST } ?: return
        val models = repository.aiModels().getOrNull() ?: return
        if (download.landedIn(models)) finishDownload(download)
    }

    private suspend fun finishDownload(download: ModelDownload) {
        val models = repository.aiModels().getOrNull()
        // The server puts a new face model to use itself, and sets the size of a detection model in use.
        val settings = if (download.model.family == "face" || download.model.active) repository.extendedServerSettings(ServerSettingsGroup.AI).getOrNull() else null
        _state.update { state ->
            // Another may have been started since.
            val done = if (state.modelDownload?.sameAs(download) == true) state.copy(modelDownload = download.copy(step = DownloadStep.DONE)) else state
            val read = if (models != null) done.withModels(models) else done
            read.withAiSettings(settings)
        }
    }

    fun checkModelUpdates() {
        if (_state.value.checkingModels) return
        _state.update { it.copy(checkingModels = true, modelCheckError = null) }
        viewModelScope.launch {
            val result = repository.checkAiModelUpdates()
            val error = result.fold({ it.error }, { serverErrorDetail(it) ?: it.friendlyMessage() })
            _state.update { state ->
                val latest = result.getOrNull()?.takeIf { it.error == null }
                    ?.models?.mapNotNull { model -> model.version?.let { model.id to it } }?.toMap()
                state.copy(checkingModels = false, modelCheckError = error, latestModels = latest ?: state.latestModels)
            }
        }
    }

    fun deleteModel(model: AiModel) {
        if (_state.value.modelsBusy) return
        _state.update { it.copy(deletingModel = model.path, deleteModelError = null) }
        viewModelScope.launch {
            val failure = repository.deleteAiModel(model.id, model.size?.content).exceptionOrNull()
            val models = repository.aiModels().getOrNull()
            // The server stops pointing at a face model it no longer has.
            val settings = if (model.family == "face") repository.extendedServerSettings(ServerSettingsGroup.AI).getOrNull() else null
            // It may be gone although the answer never came.
            val gone = failure == null || models?.none { it.installed && it.path == model.path } == true
            _state.update { state ->
                (if (models != null) state.withModels(models) else state).withAiSettings(settings).copy(
                    deletingModel = null,
                    deleteModelError = if (gone) null else model.path to (serverErrorDetail(failure) ?: failure.friendlyMessage()),
                    // It would say a model that is gone was installed.
                    modelDownload = state.modelDownload?.takeUnless { gone && it.step != DownloadStep.LOST && it.model.id == model.id && it.size == model.size?.content },
                )
            }
        }
    }

    suspend fun refreshCameraModels() {
        val before = _state.value.cameraModels
        val read = repository.cameraModels().getOrNull() ?: return
        // One saved in the meantime is newer than what was read.
        _state.update { if (it.savingCameraModel == null && it.cameraModels === before) it.copy(cameraModels = read) else it }
    }

    /** Have [camera] run the model at [path] from now on, or with null the server's own Detection Model. */
    fun chooseCameraModel(camera: CameraModel, path: String?) {
        val now = _state.value
        if (now.loading || now.saving != null || now.savingCameraModel != null || now.deletingModel != null || path == camera.path) return
        _state.update { it.copy(savingCameraModel = camera.id, cameraModelError = null, deleteModelError = null) }
        viewModelScope.launch {
            val result = repository.setCameraModel(camera.id, path)
            val read = repository.cameraModels().getOrNull()
            // It may be stored although the answer never came.
            val failure = result.exceptionOrNull()?.takeUnless { read?.cameras?.any { it.id == camera.id && it.path == path } == true }
            _state.update { state ->
                state.copy(
                    savingCameraModel = null,
                    cameraModels = read ?: result.getOrNull()?.let { state.cameraModels?.with(it) } ?: state.cameraModels,
                    cameraModelError = failure?.let { camera.id to (serverErrorDetail(it) ?: it.friendlyMessage()) },
                )
            }
        }
    }

    /** Start a backup with the stored settings. */
    fun runBackup() {
        if (_state.value.loading || _state.value.saving != null || _state.value.startingBackup) return
        _state.update { it.copy(startingBackup = true, error = null, message = null) }
        viewModelScope.launch {
            repository.runBackup()
                .onSuccess { status ->
                    _state.update { it.withBackupStatus(status).copy(startingBackup = false, message = "Backup started.") }
                }
                .onFailure { cause ->
                    _state.update { it.copy(startingBackup = false, error = serverErrorDetail(cause) ?: cause.friendlyMessage()) }
                }
        }
    }

    /** See how the running backup is going. A failed look is left for the next one. */
    suspend fun refreshBackupStatus() {
        val status = repository.extendedServerSettings(ServerSettingsGroup.BACKUP).getOrNull()?.get("status") as? JsonObject ?: return
        _state.update { state ->
            val next = state.withBackupStatus(status)
            // "Backup started." is old news once it has ended.
            if (state.backupStatus.running && !next.backupStatus.running) next.copy(message = null) else next
        }
    }

    /** Forget the last save's outcome, which was about another group. */
    fun clearStatus() = _state.update { it.copy(error = null, message = null) }

    fun discard(group: ServerSettingsGroup) {
        if (_state.value.loading || _state.value.saving != null) return
        _state.update { state -> state.copy(
            drafts = state.drafts.filterKeys { !it.startsWith("${group.name}:") },
            error = null, message = null,
        ) }
    }

    fun save(group: ServerSettingsGroup) {
        val snapshot = _state.value
        if (snapshot.loading || snapshot.saving != null || !snapshot.available(group)) return
        val payload = snapshot.payload(group)
        if (payload.isEmpty()) return
        val validation = validateServerSettings(group, snapshot.values(group), edited = payload.keys)
        if (validation != null) {
            _state.update { it.copy(message = null, error = validation) }
            return
        }
        if (group == ServerSettingsGroup.FACE_RECOGNITION && payload.keys != group.fields.map { it.key }.toSet()) {
            _state.update { it.copy(error = "Incomplete recognition configuration. Reload or use the web dashboard.") }
            return
        }
        _state.update { it.copy(saving = group, error = null, message = null) }
        viewModelScope.launch {
            repository.updateServerSettings(group, payload)
                .onSuccess { response ->
                    // Re-read even for endpoints returning database metadata instead of a settings object.
                    val refreshed = if (group.separateRead) {
                        repository.extendedServerSettings(group).getOrNull()?.let {
                            JsonObject(mapOf(group.section to sanitizeSettings(group, it)))
                        }
                    } else {
                        repository.editableServerSettings().getOrNull()
                    }
                    val failed = (response["reload_succeeded"] as? JsonPrimitive)?.booleanOrNull == false
                    // Disabling recognition deliberately makes the service unavailable.
                    val disabledRecognition = group == ServerSettingsGroup.FACE_RECOGNITION &&
                        (snapshot.values(group)["enabled"] as? JsonPrimitive)?.booleanOrNull == false
                    _state.update { it.saved(group, snapshot, payload, refreshed, failed && !disabledRecognition) }
                }
                .onFailure { cause ->
                    _state.update { it.copy(saving = null, error = serverErrorDetail(cause) ?: cause.friendlyMessage()) }
                }
        }
    }
}
