package com.daygle.aicamera.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The sounds the server can tell apart (`GET /api/sound/classes`). */
@Serializable
data class SoundClasses(val classes: List<SoundClass> = emptyList())

@Serializable
data class SoundClass(
    val id: String,
    val label: String = "",
    val description: String = "",
    @SerialName("default_threshold") val threshold: Double = 0.35,
    @SerialName("default_cooldown") val cooldown: Double = 30.0,
) {
    val displayName: String get() = label.ifBlank { id }
}

/** How listening goes on one camera (`GET /api/sound/status?camera_id=`). */
@Serializable
data class SoundStatus(
    /** Only that the listener was started: it may still hear nothing, see [detector] and [backend]. */
    val running: Boolean = false,
    /** `listening`, `detected:dog_bark`, `unavailable: no audio track in stream`, `error: ...` */
    @SerialName("detector_status") val detector: String? = null,
    /** The model that tells sounds apart: `yamnet_tflite`, `loading` or `unavailable`. */
    val backend: String? = null,
    @SerialName("backend_reason") val backendReason: String? = null,
)
