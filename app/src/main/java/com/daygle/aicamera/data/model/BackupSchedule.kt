package com.daygle.aicamera.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** `GET /api/settings/system/backup-schedule`. */
@Serializable
data class BackupScheduleResponse(
    val settings: JsonObject,
    val status: JsonObject = JsonObject(emptyMap()),
    /** Left out unless asked for. */
    val drives: List<BackupDrive> = emptyList(),
)

/** `POST /api/settings/system/backup-schedule/run`. */
@Serializable
data class BackupRunResponse(val status: JsonObject)

/** How the automatic backups are going. */
@Serializable
data class BackupStatus(
    val running: Boolean = false,
    /** Why the last one failed; blank once one succeeds. */
    val error: String? = null,
    @SerialName("last_failure") val lastFailure: String? = null,
    @SerialName("last_success") val lastSuccess: String? = null,
    /** Where the last good one was saved. */
    val file: String? = null,
    @SerialName("size_bytes") val sizeBytes: Long? = null,
)

/** A drive connected to the server that backups could go to. */
@Serializable
data class BackupDrive(
    val path: String,
    @SerialName("free_bytes") val freeBytes: Long? = null,
    /** Why it can't take each kind of backup (`database`, `full`); blank when it can. */
    val problems: Map<String, String> = emptyMap(),
) {
    fun problem(contents: String): String? = problems[contents]?.takeIf { it.isNotBlank() }
}
