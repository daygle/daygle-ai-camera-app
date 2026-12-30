package com.daygle.aicamera.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.daygle.aicamera.data.ServerSettingsGroup
import com.daygle.aicamera.data.model.BackupDrive
import com.daygle.aicamera.data.model.BackupStatus
import com.daygle.aicamera.ui.LocalUse24Hour
import com.daygle.aicamera.ui.components.SettingsDivider
import com.daygle.aicamera.ui.components.SettingsRow
import com.daygle.aicamera.ui.components.SettingsSection
import com.daygle.aicamera.ui.formatTimestamp
import com.daygle.aicamera.ui.stats.formatBytes
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

private const val POLL_MS = 3_000L

/** How the automatic backups are going, and a way to make one now. */
@Composable
internal fun BackupStatusSection(state: ServerSettingsUiState, onRun: () -> Unit, onPoll: suspend () -> Unit) {
    val status = state.backupStatus
    val poll by rememberUpdatedState(onPoll)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(status.running, lifecycle) {
        if (status.running) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    delay(POLL_MS)
                    poll()
                }
            }
        }
    }
    SettingsSection(title = "Status", icon = Icons.Filled.Info) {
        if (status.failed) {
            SettingsRow(
                title = "Last Backup Failed",
                subtitle = status.lastFailure?.let { formatTimestamp(it, LocalUse24Hour.current) },
                value = status.error,
            )
            SettingsDivider()
        }
        SettingsRow(
            title = if (status.failed) "Last Good Backup" else "Last Backup",
            subtitle = status.file.takeIf { status.lastSuccess != null },
            value = status.lastSuccess?.let { at ->
                listOfNotNull(formatTimestamp(at, LocalUse24Hour.current), status.sizeBytes?.let(::formatBytes)).joinToString(" · ")
            } ?: "None Yet",
        )
        SettingsDivider()
        val blocked = backupBlocked(state)
        SettingsRow(
            title = if (status.running) "Backing Up…" else "Back Up Now",
            subtitle = blocked,
            enabled = blocked == null && !status.running && !state.startingBackup && state.saving == null,
            onClick = onRun,
        )
    }
}

private val BackupStatus.failed get() = !running && !error.isNullOrBlank()

/** Why a backup can't be started, which uses the stored settings. Null when it can. */
internal fun backupBlocked(state: ServerSettingsUiState): String? = when {
    state.dirty(ServerSettingsGroup.BACKUP) -> "Save your changes first."
    storedDrive(state).isBlank() -> "Choose a drive and save first."
    else -> null
}

private fun storedDrive(state: ServerSettingsUiState): String =
    (state.baseline(ServerSettingsGroup.BACKUP)[BACKUP_DRIVE] as? JsonPrimitive)?.content.orEmpty()

/** What the row of the chosen drive warns about, if anything. */
internal fun driveNote(drives: List<BackupDrive>?, path: String, contents: String, error: String?): String? = when {
    drives == null -> error?.let { "Couldn't look for drives. $it" } ?: "Looking for drives…"
    path.isNotBlank() -> {
        val drive = drives.firstOrNull { it.path == path }
        if (drive == null) "Not connected." else drive.problem(contents)
    }
    drives.isEmpty() -> "No other drive was found. Mount one on the server under /mnt, /media, /srv or /backup, then reload."
    else -> null
}

/** The backup drive as a row: the drives connected to the server to choose from. */
@Composable
internal fun BackupDriveRow(
    field: SettingField,
    value: JsonElement?,
    contents: String,
    state: ServerSettingsUiState,
    onChange: (JsonPrimitive) -> Unit,
) {
    var choosing by remember { mutableStateOf(false) }
    val path = field.display(value)
    val drives = state.backupDrives
    if (choosing && drives != null) {
        SelectionDialog(
            title = field.label,
            options = buildList {
                if (path.isNotBlank() && drives.none { it.path == path }) add(path to path)
                drives.forEach { add(it.path to listOfNotNull(it.path, it.freeBytes?.let { free -> "${formatBytes(free)} free" }).joinToString(" · ")) }
            },
            selectedKey = path,
            onSelect = { onChange(JsonPrimitive(it)) },
            onDismiss = { choosing = false },
            unavailable = drives.mapNotNull { drive -> drive.problem(contents)?.let { drive.path to it } }.toMap(),
        )
    }
    SettingsRow(
        title = field.label,
        subtitle = driveNote(drives, path, contents, state.backupDrivesError),
        value = field.summary(value),
        enabled = state.saving == null && !drives.isNullOrEmpty(),
        onClick = { choosing = true },
    )
}
