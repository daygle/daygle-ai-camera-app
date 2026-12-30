package com.daygle.aicamera.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Which detection model each camera runs (`GET /api/camera-models`, admins only). */
@Serializable
data class CameraModels(
    /** The one a camera without a model of its own runs. */
    @SerialName("default_model") val default: DefaultModel = DefaultModel(),
    val cameras: List<CameraModel> = emptyList(),
    /** Every model file on the server, those that can't be chosen for a camera too. */
    val models: List<CameraModelOption> = emptyList(),
)

@Serializable
data class DefaultModel(@SerialName("model_path") val path: String? = null)

@Serializable
data class CameraModel(
    val id: String,
    val name: String = "",
    /** The camera's own model; null when it runs the default one. */
    @SerialName("model_path") val path: String? = null,
    /** Name of the model it runs, its own or the default one. */
    @SerialName("model_name") val modelName: String? = null,
    /** Whether the server still has the file of the model it runs. */
    @SerialName("model_exists") val modelExists: Boolean = true,
) {
    val displayName: String get() = name.ifBlank { id }
}

@Serializable
data class CameraModelOption(val path: String, val label: String, val assignable: Boolean = true)

@Serializable
data class CameraModelRequest(@SerialName("model_path") val path: String)

@Serializable
data class CameraModelResponse(val camera: CameraModel)
