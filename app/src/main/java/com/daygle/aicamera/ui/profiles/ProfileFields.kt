package com.daygle.aicamera.ui.profiles

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Timer
import com.daygle.aicamera.data.ServerSettingsGroup
import com.daygle.aicamera.ui.settings.FieldKind
import com.daygle.aicamera.ui.settings.FieldSection
import com.daygle.aicamera.ui.settings.SettingField
import com.daygle.aicamera.ui.settings.fields
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * The settings a profile can hold: the Live Performance ones, with the same
 * names and limits, except those the server applies to every camera (such as
 * the motion algorithm).
 */
internal val profileSections: List<FieldSection> = run {
    val live = ServerSettingsGroup.LIVE.fields.associateBy { it.key }
    fun fields(vararg keys: String) = keys.map(live::getValue)
    listOf(
        FieldSection("Detection Timing", Icons.Filled.Timer, fields(
            "detection_interval_seconds",
            "face_detection_interval_seconds",
            "ingest_frame_fps",
            "adaptive_detection_enabled",
            "background_detection_enabled",
        )),
        FieldSection("Detection Confirmation", Icons.Filled.DoneAll, fields(
            "detection_confirm_frames",
            "detection_confirm_window",
            "detection_confirm_iou",
            "detection_confirm_skip_confidence",
        )),
        FieldSection("Object Detection", Icons.Filled.CenterFocusStrong, fields(
            "always_run_object_detection",
            "periodic_scan_interval_seconds",
            "object_detection_region_boost",
            "object_detection_tiling",
            "object_detection_low_light",
            "object_detection_second_look",
            "object_detection_ai_near_miss",
        )),
        FieldSection("Motion Detection", Icons.AutoMirrored.Filled.DirectionsRun, fields(
            "motion_pixel_threshold",
            "motion_denoise",
            "motion_shadow_suppression",
            "motion_frame_width",
            "motion_frame_height",
        )),
    )
}

/** A value as its row shows it. */
internal fun SettingField.profileValue(value: JsonElement): String =
    if (kind == FieldKind.BOOLEAN) {
        if ((value as? JsonPrimitive)?.booleanOrNull == true) "Enabled" else "Disabled"
    } else {
        summary(value)
    }

/** "Global Default", with the server's current value when it is known. */
internal fun SettingField.globalDefault(defaults: JsonObject): String =
    defaults[key]?.let { "Global Default (${profileValue(it)})" } ?: "Global Default"

/**
 * Why the server would not use [field] with these [settings], or null when it
 * does. As on the web page, the setting can still be changed.
 */
internal fun inactiveReason(field: SettingField, settings: JsonObject, defaults: JsonObject): String? {
    fun effective(key: String) = (settings[key] ?: defaults[key]) as? JsonPrimitive
    return when (field.key) {
        "periodic_scan_interval_seconds" ->
            "Not used while Always Run Object Detection is enabled."
                .takeIf { effective("always_run_object_detection")?.booleanOrNull == true }
        "detection_confirm_window", "detection_confirm_iou", "detection_confirm_skip_confidence" ->
            "Only used when Required Detections is above 1."
                .takeIf { effective("detection_confirm_frames")?.doubleOrNull?.let { it <= 1 } == true }
        else -> null
    }
}
