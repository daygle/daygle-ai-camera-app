package com.daygle.aicamera.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** The server's camera profiles (`GET /api/camera-profile-presets`, admins only). */
@Serializable
data class CameraProfilesResponse(
    val presets: List<CameraProfile> = emptyList(),
)

/**
 * A named set of detection settings for [mode] (`day` or `night`) that cameras
 * choose from. [settings] holds only what the profile changes: a setting it
 * leaves out follows the server's Live Performance value. Built-in profiles
 * cannot be edited.
 */
@Serializable
data class CameraProfile(
    val id: String,
    val name: String,
    val mode: String,
    val builtin: Boolean = false,
    val settings: JsonObject = JsonObject(emptyMap()),
    /** Names of the cameras that use the profile. */
    @SerialName("used_by") val usedBy: List<String> = emptyList(),
)

/** Body of a profile create or update. [settings] replaces the stored ones whole. */
@Serializable
data class CameraProfileRequest(
    val name: String,
    val mode: String,
    val settings: JsonObject,
)
