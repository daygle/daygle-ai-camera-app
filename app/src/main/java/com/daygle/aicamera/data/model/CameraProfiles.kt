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

/** `GET /api/cameras` as administrators see it, for the profiles each camera uses. */
@Serializable
data class ProfiledCamerasResponse(
    val cameras: List<ProfiledCamera> = emptyList(),
)

@Serializable
data class ProfiledCamera(
    val id: String,
    val name: String? = null,
    /** IANA name; the camera's day and night start times are in it. */
    val timezone: String = "UTC",
    val latitude: Double? = null,
    val longitude: Double? = null,
    @SerialName("detection_profiles") val choice: CameraProfileChoice = CameraProfileChoice(),
) {
    val displayName: String get() = name?.takeIf { it.isNotBlank() } ?: id
}

/** Which profiles a camera uses, and how it switches between them. */
@Serializable
data class CameraProfileChoice(
    /** The profile in use now: `day` or `night`. */
    val active: String = "day",
    /** What switches [active]: `manual`, `schedule`, `solar` or `onvif`. */
    val source: String = "manual",
    /** `HH:mm`. With `solar` the server sets both every day. */
    @SerialName("day_start") val dayStart: String = "07:00",
    @SerialName("night_start") val nightStart: String = "19:00",
    /** Null on a camera that keeps settings of its own instead of a profile's. */
    @SerialName("day_preset_id") val dayProfileId: String? = null,
    @SerialName("night_preset_id") val nightProfileId: String? = null,
)

/** Today's sunrise and sunset (`HH:mm`) at a place, in the timezone asked for. */
@Serializable
data class SunTimes(
    @SerialName("day_start") val sunrise: String,
    @SerialName("night_start") val sunset: String,
)
