package com.daygle.aicamera.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import com.daygle.aicamera.data.ServerSettingsGroup
import com.daygle.aicamera.data.model.AiModel
import com.daygle.aicamera.data.model.OllamaModel
import com.daygle.aicamera.data.model.OllamaStatus
import com.daygle.aicamera.ui.PollWhile
import com.daygle.aicamera.ui.components.SettingsDivider
import com.daygle.aicamera.ui.components.SettingsRow
import com.daygle.aicamera.ui.components.SettingsSection
import com.daygle.aicamera.ui.stats.formatBytes
import kotlinx.serialization.json.JsonPrimitive

/** Whether models can't be installed, updated or deleted just now. */
internal val ServerSettingsUiState.modelsBusy: Boolean
    get() = loading || saving != null || deletingModel != null || savingCameraModel != null || modelDownload?.step == DownloadStep.RUNNING

/**
 * Whether the server could make [model] again better than it is. The server
 * keeps one version for all sizes of a model, so each size is compared here.
 */
internal fun ServerSettingsUiState.hasUpdate(model: AiModel): Boolean {
    if (model.updateForCloseUps) return true
    val latest = latestModels[model.id] ?: return false
    return newerVersion(latest, model.installedVersion.orEmpty())
}

/** Compares dotted versions as the server does; one that can't be read is older than any other. */
internal fun newerVersion(latest: String, installed: String): Boolean {
    fun parts(version: String): List<Int> = version.split('.').map { it.toIntOrNull() ?: return listOf(0) }
    val (new, old) = parts(latest) to parts(installed)
    return (0 until maxOf(new.size, old.size)).map { (new.getOrNull(it) ?: -1).compareTo(old.getOrNull(it) ?: -1) }
        .firstOrNull { it != 0 }.let { it != null && it > 0 }
}

internal fun updateCount(count: Int): String = if (count == 0) "Everything is up to date." else "${counted(count, "update")} available."

internal fun checkNote(models: List<OllamaModel>): String {
    val unknown = models.count { it.updateAvailable == null }
    val updates = models.count { it.updateAvailable == true }
    return when {
        unknown == 0 -> updateCount(updates)
        updates == 0 -> "No updates found. ${counted(unknown, "model")} couldn't be checked."
        else -> "${updateCount(updates)} ${counted(unknown, "model")} couldn't be checked."
    }
}

/** The cameras that were given [model] as their own. */
internal fun ServerSettingsUiState.camerasUsing(model: AiModel): List<String> =
    cameraModels?.cameras.orEmpty().filter { it.path == model.path }.map { it.displayName }

/** Why a detection model can't be deleted, or null when it can. The server refuses the ones in use too. */
internal fun ServerSettingsUiState.keepReason(model: AiModel): String? {
    val (key, setting) = if (model.family == "face") "face_model_path" to "Face Model" else "model_path" to "Detection Model"
    fun chosen(values: Map<String, *>) = (values[key] as? JsonPrimitive)?.content == model.path
    val cameras = camerasUsing(model)
    val lost = modelDownload?.takeIf { it.updating && it.step == DownloadStep.LOST }
    return when {
        // An update that is still running would bring it back. One that isn't can be started again.
        lost?.model?.path == model.path -> "The server may still be updating it. To delete it, wait for that or update it again first."
        !model.canDelete && model.family == "face" -> "It is in use. To delete it, choose another Face Model or turn the face detector off, and save."
        !model.canDelete -> "It is in use. To delete it, choose another Detection Model and save."
        cameras.isNotEmpty() -> "It is in use by ${cameras.joinToString()}. To delete it, choose another under Camera Models."
        // Saving would then point at a model that is gone.
        chosen(values(ServerSettingsGroup.AI)) && !chosen(baseline(ServerSettingsGroup.AI)) ->
            "You have chosen it as the $setting but not saved. To delete it, choose another first."
        else -> null
    }
}

/** Why a vision model can't be deleted, or null when it can. The server leaves this to its clients. */
internal fun ServerSettingsUiState.keepReason(model: OllamaModel, ollama: OllamaStatus): String? {
    val group = ServerSettingsGroup.AI_CHECKS
    // As it is stored, and with the changes not saved yet.
    val used = listOf(copy(drafts = emptyMap()), this).any { state ->
        val name = (state.values(group)[VISION_MODEL] as? JsonPrimitive)?.content.orEmpty()
        usesOllama(state, ollama) && tagged(name) == tagged(model.name)
    }
    return if (used) "It is in use. To delete it, choose another Model and save." else null
}

/** The detection models on the server: what they are, and updating and deleting them. */
@Composable
internal fun InstalledModelsSection(state: ServerSettingsUiState, viewModel: ServerSettingsViewModel) {
    // Again after a save, which changes which of them are in use.
    LaunchedEffect(state.baseline(ServerSettingsGroup.AI)) { viewModel.refreshModels() }
    val job = state.modelDownload
    PollWhile(job?.step == DownloadStep.LOST, everyMs = 15_000, poll = viewModel::refreshLostDownload)
    // Older servers don't say which model a file is.
    val models = state.installedModels.filter { it.id.isNotEmpty() }
    if (models.isEmpty()) return
    SettingsSection(title = "Installed Models", icon = Icons.Filled.Storage) {
        models.forEach { model ->
            val own = job?.takeIf { it.updating && it.model.path == model.path }
            val update = state.hasUpdate(model)
            InstalledModelRow(
                name = model.label,
                details = listOfNotNull(
                    "In use".takeIf { model.active },
                    state.camerasUsing(model).size.takeIf { it > 0 }?.let { "Used by ${counted(it, "camera")}" },
                    model.sizeBytes?.let(::formatBytes),
                    model.installedVersion?.takeIf { it != "unknown" }?.let { "Version $it" },
                ).joinToString(" · "),
                note = when {
                    state.deletingModel == model.path -> "Deleting…"
                    state.deleteModelError?.first == model.path -> "Couldn't delete it. ${state.deleteModelError.second}"
                    own != null -> downloadNote(own)
                    update -> "Update available"
                    else -> null
                },
                about = listOfNotNull(
                    when {
                        !update -> null
                        model.updateForCloseUps -> "An update gives tall close-ups their full detail back. It can take several minutes."
                        else -> "Updating makes it again with version ${state.latestModels[model.id]}. It can take several minutes."
                    },
                    "Updating also makes it the Face Model.".takeIf { update && model.family == "face" && !model.active },
                ),
                keep = state.keepReason(model),
                deleting = listOfNotNull(
                    "It can be downloaded again later.",
                    "The Face Model setting is cleared.".takeIf { model.family == "face" && model.active },
                ).joinToString(" "),
                enabled = !state.modelsBusy,
                onUpdate = { viewModel.updateModel(model) }.takeIf { update && model.size != null },
                onDelete = { viewModel.deleteModel(model) },
            )
            SettingsDivider()
        }
        val note = state.modelCheckError ?: if (state.latestModels.isEmpty()) null else updateCount(models.count(state::hasUpdate))
        CheckRow(state.checkingModels, note, viewModel::checkModelUpdates)
    }
}

/** The models on the server's own Ollama, those that can't read pictures too. */
@Composable
internal fun InstalledVisionModelsSection(state: ServerSettingsUiState, checks: AiChecksViewModel, ai: AiChecksUiState) {
    val ollama = ai.ollama ?: return
    PollWhile(ollama.pull.running, poll = checks::refreshOllama)
    if (ollama.models.isEmpty()) return
    SettingsSection(title = "Installed Models", icon = Icons.Filled.Storage) {
        ollama.models.forEach { model ->
            val keep = state.keepReason(model, ollama)
            val updating = ollama.pull.kind == "update" && ollama.pull.model?.let(::tagged) == tagged(model.name)
            InstalledModelRow(
                name = model.name,
                details = listOfNotNull(
                    "In use".takeIf { keep != null },
                    modelBytes(model.size),
                    "Can't read pictures".takeIf { model.vision == false },
                ).joinToString(" · "),
                note = when {
                    ai.deleting == model.name -> "Deleting…"
                    ai.modelError?.first == model.name -> ai.modelError.second
                    else -> (if (updating) pullNote(ai, emptyList()) else null) ?: "Update available".takeIf { model.updateAvailable == true }
                },
                about = listOfNotNull(
                    "Updating downloads only what changed.".takeIf { model.updateAvailable == true },
                    model.updateError?.let { "Not checked for updates: $it" },
                ),
                keep = keep,
                deleting = "It can be downloaded again later.",
                enabled = !ai.modelsBusy && state.saving == null,
                onUpdate = { checks.updateModel(model.name) }.takeIf { model.updateAvailable == true },
                onDelete = { checks.deleteModel(model.name) },
            )
            SettingsDivider()
        }
        val note = ai.modelCheckError ?: if (ai.modelsChecked) checkNote(ollama.models) else null
        CheckRow(ai.checkingModels, note, checks::checkModelUpdates)
    }
}

@Composable
private fun CheckRow(checking: Boolean, note: String?, onCheck: () -> Unit) {
    SettingsRow(title = "Check for Updates", value = if (checking) "Checking…" else note, enabled = !checking, onClick = onCheck)
}

/** A model, opening what can be done with it. [keep] says why it can't be deleted. */
@Composable
private fun InstalledModelRow(
    name: String,
    details: String,
    note: String?,
    about: List<String>,
    keep: String?,
    deleting: String,
    enabled: Boolean,
    onUpdate: (() -> Unit)?,
    onDelete: () -> Unit,
) {
    var open by remember(name) { mutableStateOf(false) }
    var confirming by remember(name) { mutableStateOf(false) }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    (listOf(details) + about + listOfNotNull(keep)).forEach { Text(it) }
                }
            },
            confirmButton = {
                if (onUpdate != null) TextButton(onClick = {
                    open = false
                    onUpdate()
                }) { Text("Update") }
            },
            dismissButton = {
                TextButton(onClick = { open = false }) { Text("Close") }
                if (keep == null) TextButton(onClick = {
                    open = false
                    confirming = true
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
        )
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Delete $name?") },
            text = { Text(deleting) },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    onDelete()
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } },
        )
    }
    SettingsRow(title = name, subtitle = details, value = note, enabled = enabled, onClick = { open = true })
}
