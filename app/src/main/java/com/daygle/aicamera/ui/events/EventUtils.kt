package com.daygle.aicamera.ui.events

import com.daygle.aicamera.data.model.Detection
import com.daygle.aicamera.data.model.Event
import com.daygle.aicamera.data.model.metadataDouble
import com.daygle.aicamera.data.model.metadataLabel
import com.daygle.aicamera.data.model.metadataString
import com.daygle.aicamera.data.model.objectId
import com.daygle.aicamera.data.model.soundId
import com.daygle.aicamera.ui.formatEventLabel
import com.daygle.aicamera.ui.isMotionDetection
import com.daygle.aicamera.ui.isSoundDetection
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

internal fun isMotionEvent(event: Event): Boolean =
    isMotionDetection(event.source, event.triggerType, event.triggerLabel, event.detections.map { it.label })

internal fun isSoundEvent(event: Event): Boolean =
    isSoundDetection(event.source, event.triggerType, event.triggerLabel, event.detections.map { it.label })

/** The sound or object an event is called after, which its colour goes by; null for motion. */
internal fun Event.colorLabel(): String? {
    val named = listOf(triggerLabel) + detections.sortedByDescending { it.confidence }.map { it.label } + metadataLabel()
    return if (isSoundEvent(this)) soundId(named) else objectId(named)
}

/**
 * The detections a list row sums up. A sound event may carry none: what was
 * heard, and how surely, is then in its metadata.
 */
internal fun Event.summaryDetections(): List<Detection> {
    if (detections.isNotEmpty() || source != "sound") return detections
    val label = metadataString("label") ?: return emptyList()
    val confidence = metadataDouble("confidence") ?: return emptyList()
    return listOf(Detection(label, confidence))
}

/** Behavioural-intelligence events (tripwires, loitering, unusual time-of-day). */
internal fun Event.isBehaviourEvent(): Boolean =
    source.equals("behaviour", ignoreCase = true)

/**
 * Camera id that produced this event. Behaviour events carry `source=behaviour`;
 * their real camera lives in `metadata.camera_id`, so camera filters keep working.
 */
internal fun Event.filterCameraId(): String? =
    if (isBehaviourEvent()) metadataString("camera_id") else source

/**
 * Display name of the camera that produced this event: the configured name from
 * [cameraNames] (camera id -> name), else the name the server stored in the
 * event metadata, else the prettified camera id. Sound and behaviour events
 * carry their camera in `metadata.camera_id`; detection events in `source`.
 */
internal fun Event.cameraDisplayName(cameraNames: Map<String, String>): String? {
    val id = metadataString("camera_id")?.takeIf { it.isNotBlank() }
        ?: source?.takeIf { src -> src.isNotBlank() && NON_CAMERA_SOURCES.none { it.equals(src, ignoreCase = true) } }
    return id?.let { cameraNames[it] }?.takeIf { it.isNotBlank() }
        ?: metadataString("camera_name")?.takeIf { it.isNotBlank() }
        ?: id?.let(::formatEventLabel)
}

private val NON_CAMERA_SOURCES = setOf("sound", "behaviour", "rtsp")

/**
 * Human context for a behaviour event - "Person crossed Driveway Line (inbound)
 * in Front Yard". Prefers the alert message the server composes; for events
 * without a fired alert falls back to the event metadata. Null for
 * non-behaviour events without a zone.
 */
internal fun Event.behaviourContext(): String? {
    if (!isBehaviourEvent()) return null
    alert?.message?.takeIf { it.isNotBlank() }?.let { return it }
    val zone = metadataString("zone_name") ?: return null
    val subject = metadataString("label")?.replaceFirstChar { it.uppercaseChar() } ?: "Object"
    return when (metadataString("source")) {
        "line-crossing" -> "$subject crossed ${metadataString("tripwire_name") ?: "a tripwire"} in $zone"
        "loiter" -> "$subject loitering in $zone (${metadataDouble("dwell_seconds")?.toInt() ?: 0}s)"
        "time_of_day" -> "$subject in $zone at an unusual time"
        else -> "$subject in $zone"
    }
}

internal fun dateRangeLabel(start: LocalDate?, end: LocalDate?): String {
    if (start == null && end == null) return "Anytime"
    val formatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        .withLocale(Locale.getDefault())
    if (start != null && end != null) {
        if (start == end) return if (start == LocalDate.now()) "Today" else start.format(formatter)
        return "${start.format(formatter)} - ${end.format(formatter)}"
    }
    if (start != null) return "From ${start.format(formatter)}"
    return if (end != null) "Until ${end.format(formatter)}" else "Anytime"
}
