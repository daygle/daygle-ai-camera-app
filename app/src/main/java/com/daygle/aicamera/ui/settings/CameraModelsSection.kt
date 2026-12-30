package com.daygle.aicamera.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.daygle.aicamera.data.ServerSettingsGroup
import com.daygle.aicamera.data.model.CameraModel
import com.daygle.aicamera.data.model.CameraModels
import com.daygle.aicamera.ui.components.SettingsDivider
import com.daygle.aicamera.ui.components.SettingsRow
import com.daygle.aicamera.ui.components.SettingsSection

/** The choice of following the server's own Detection Model, named when it is known. */
internal fun CameraModels.defaultLabel(): String {
    val path = default.path ?: return "Default"
    val name = models.firstOrNull { it.path == path }?.label
        ?: cameras.firstOrNull { it.path == null }?.modelName
        ?: path.substringAfterLast('/')
    return "Default ($name)"
}

/**
 * What [camera] can run, by path: null follows the default. The model it has
 * is always among them, so a camera whose file is gone doesn't seem to follow it.
 */
internal fun CameraModels.options(camera: CameraModel): List<Pair<String?, String>> {
    val models = models.filter { it.assignable }.map { it.path to it.label }
    val gone = camera.path?.takeIf { path -> models.none { it.first == path } }
        ?.let { it to "${camera.modelName ?: it.substringAfterLast('/')} (File Missing)" }
    return listOf(null to defaultLabel()) + listOfNotNull(gone) + models
}

/** With [camera] as the server stored it. */
internal fun CameraModels.with(camera: CameraModel): CameraModels =
    copy(cameras = cameras.map { if (it.id == camera.id) camera else it })

/** The detection model each camera runs. A choice is saved at once, as on the web page. */
@Composable
internal fun CameraModelsSection(state: ServerSettingsUiState, viewModel: ServerSettingsViewModel) {
    // Again after a save, which can change the default, and when models come and go.
    LaunchedEffect(state.baseline(ServerSettingsGroup.AI), state.installedModels) { viewModel.refreshCameraModels() }
    val all = state.cameraModels ?: return
    if (all.cameras.isEmpty()) return
    var choosing by rememberSaveable { mutableStateOf<String?>(null) }
    all.cameras.firstOrNull { it.id == choosing }?.let { camera ->
        SelectionDialog(
            title = camera.displayName,
            options = all.options(camera),
            selectedKey = camera.path,
            onSelect = { viewModel.chooseCameraModel(camera, it) },
            onDismiss = { choosing = null },
        )
    }
    SettingsSection(title = "Camera Models", icon = Icons.Filled.Videocam) {
        all.cameras.forEachIndexed { index, camera ->
            if (index > 0) SettingsDivider()
            SettingsRow(
                title = camera.displayName,
                subtitle = when {
                    state.cameraModelError?.first == camera.id -> "Couldn't change it. ${state.cameraModelError.second}"
                    camera.path == null && !camera.modelExists -> "The model's file is missing."
                    else -> null
                },
                value = if (state.savingCameraModel == camera.id) "Saving…" else all.options(camera).first { it.first == camera.path }.second,
                enabled = !state.loading && state.saving == null && state.savingCameraModel == null && state.deletingModel == null,
                onClick = { choosing = camera.id },
            )
        }
    }
}
