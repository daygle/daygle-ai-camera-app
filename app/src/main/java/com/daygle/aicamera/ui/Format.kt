package com.daygle.aicamera.ui

import android.text.format.DateFormat
import androidx.compose.runtime.staticCompositionLocalOf
import com.daygle.aicamera.data.model.Detection
import com.daygle.aicamera.data.model.Recording
import com.daygle.aicamera.data.model.TimelineSegmentDto
import com.daygle.aicamera.data.model.isMotionLabel
import com.daygle.aicamera.data.model.isObjectLabel
import com.daygle.aicamera.data.model.isSoundLabel
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

/**
 * Whether times should be shown in 24-hour format, sourced from the app's
 * "24-hour time" preference and provided at the app root (see DaygleTheme).
 */
val LocalUse24Hour = staticCompositionLocalOf { false }

/**
 * True when an item's source, trigger or labels identify a sound detection.
 * A sound heard during a clip that something else started does not make it one.
 * Shared by every list filter, badge and timeline lane so they classify alike.
 */
fun isSoundDetection(
    source: String?,
    triggerType: String?,
    triggerLabel: String?,
    labels: Iterable<String>,
): Boolean =
    source.equals("sound", ignoreCase = true) ||
        triggerType.equals("sound", ignoreCase = true) ||
        isSoundLabel(triggerLabel) ||
        (labels.any(::isSoundLabel) && labels.none(::isObjectLabel))

/**
 * True when an item's source, trigger or labels identify a motion detection
 * and it names no object. The server stores the motion that woke the detector
 * beside the cat it found, and that is an object detection, as on the web.
 */
fun isMotionDetection(
    source: String?,
    triggerType: String?,
    triggerLabel: String?,
    labels: Iterable<String>,
): Boolean {
    if (isObjectLabel(triggerLabel) || labels.any(::isObjectLabel)) return false
    return source.equals("motion", ignoreCase = true) ||
        triggerType.equals("motion", ignoreCase = true) ||
        isMotionLabel(triggerLabel) ||
        labels.any(::isMotionLabel)
}

/**
 * True for a segment of always-on recording: no event started it and it has no
 * trigger label. Event clips made while always-on recording is enabled carry
 * the same trigger type, so that alone does not tell.
 */
fun isContinuousRecording(eventId: Int?, triggerType: String?, triggerLabel: String?): Boolean =
    eventId == null && triggerLabel.isNullOrBlank() &&
        triggerType?.trim()?.lowercase(Locale.ROOT) in setOf("continuous", "none", "off")

fun Recording.isSound(): Boolean = isSoundDetection(source, triggerType, triggerLabel, labels)
fun Recording.isMotion(): Boolean = isMotionDetection(source, triggerType, triggerLabel, labels)
fun Recording.isContinuous(): Boolean = isContinuousRecording(eventId, triggerType, triggerLabel)
fun TimelineSegmentDto.isSound(): Boolean = isSoundDetection(source, triggerType, triggerLabel, labels)
fun TimelineSegmentDto.isMotion(): Boolean = isMotionDetection(source, triggerType, triggerLabel, labels)
fun TimelineSegmentDto.isContinuous(): Boolean = isContinuousRecording(eventId, triggerType, triggerLabel)

// DateTimeFormatter.ofPattern is expensive, and list rows call these on every
// item during scrolling/recomposition, so instances are cached per (24h, locale).
private val displayFormatters = ConcurrentHashMap<Pair<Boolean, Locale>, DateTimeFormatter>()
private val timeFormatters = ConcurrentHashMap<Pair<Boolean, Locale>, DateTimeFormatter>()

/**
 * Localized date + time formatter that honors the app's 24-hour preference.
 * Builds the pattern from a skeleton so the hour cycle (H vs h) is forced while
 * the rest stays locale-appropriate.
 */
private fun displayFormatter(use24Hour: Boolean): DateTimeFormatter =
    displayFormatters.getOrPut(use24Hour to Locale.getDefault()) {
        val locale = Locale.getDefault()
        val skeleton = "yMMMd" + if (use24Hour) "Hm" else "hm"
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)
    }

/** Localized time-of-day formatter that honors the app's 24-hour preference. */
fun timeFormatter(use24Hour: Boolean, locale: Locale = Locale.getDefault()): DateTimeFormatter =
    timeFormatters.getOrPut(use24Hour to locale) {
        val skeleton = if (use24Hour) "Hm" else "hm"
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)
    }

/** Render an ISO-8601 timestamp from the server in the device's local time zone. */
fun formatTimestamp(iso: String?, use24Hour: Boolean): String {
    if (iso.isNullOrBlank()) return "-"
    return try {
        parseTimestamp(iso)
            ?.atZoneSameInstant(ZoneId.systemDefault())
            ?.format(displayFormatter(use24Hour))
            ?: iso
    } catch (_: Exception) {
        iso
    }
}

/**
 * Parse an ISO-8601 server timestamp, returning null instead of throwing.
 *
 * The server (FastAPI) usually emits offsets like `2026-01-02T03:04:05+00:00`,
 * but a naive `...T03:04:05` (no offset) is also possible. Strict
 * [OffsetDateTime.parse] rejects the naive form, which previously made every
 * recording disappear from date-based views such as the Timeline. Treat naive
 * timestamps as server-local UTC so they still render and filter.
 */
fun parseTimestamp(iso: String?): OffsetDateTime? {
    if (iso.isNullOrBlank()) return null
    return try {
        OffsetDateTime.parse(iso)
    } catch (_: DateTimeParseException) {
        try {
            LocalDateTime.parse(iso).atOffset(ZoneOffset.UTC)
        } catch (_: Exception) {
            null
        }
    } catch (_: Exception) {
        null
    }
}

/** Milliseconds in a day: the unit Material 3's date pickers count in. */
private const val MILLIS_PER_DAY = 86_400_000L

/**
 * A [LocalDate] as the UTC-midnight epoch milliseconds Material 3's date
 * pickers take (`rememberDatePickerState`, `rememberDateRangePickerState`).
 *
 * The picker's calendar is UTC-based, so converting through the device's zone
 * moved the preselected or picked day by one wherever the local date differs
 * from the UTC one (any negative offset for a picked date, any positive offset
 * for a preselected one).
 */
fun datePickerMillis(date: LocalDate?): Long? = date?.toEpochDay()?.let { it * MILLIS_PER_DAY }

/** The [LocalDate] a Material 3 date picker's UTC-midnight [millis] stands for. */
fun datePickerDate(millis: Long?): LocalDate? =
    millis?.let { runCatching { LocalDate.ofEpochDay(Math.floorDiv(it, MILLIS_PER_DAY)) }.getOrNull() }

/**
 * Map technical terms to user-friendly ones (e.g. 'rtsp' -> 'Object')
 * and ensure title-casing.
 */
fun formatEventLabel(text: String?): String {
    if (text.isNullOrBlank()) return ""
    val normalized = text.replace('_', ' ')
    val mapped = when (normalized.lowercase(Locale.ROOT)) {
        "rtsp" -> "Object"
        else -> normalized
    }
    return mapped.split(' ').filter { it.isNotBlank() }.joinToString(" ") { word ->
        word.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
    }
}

/** Human-friendly duration such as `1:05` or `0:42`. */
fun formatDuration(seconds: Double): String {
    val total = seconds.toLong().coerceAtLeast(0)
    val minutes = total / 60
    val secs = total % 60
    return String.format(Locale.getDefault(), "%d:%02d", minutes, secs)
}

/**
 * Changed-pixel share as a percentage, matching the server's motion pills:
 * one decimal below 10% (small moves are the common case), whole numbers above.
 */
fun formatMotionFraction(fraction: Double): String {
    val percent = fraction.coerceIn(0.0, 1.0) * 100
    if (percent > 0 && percent < 0.1) return "<0.1%"
    return if (percent < 10) String.format(Locale.US, "%.1f%%", percent) else "${Math.round(percent)}%"
}

/**
 * One-line detection summary, e.g. "Person (92%), Motion (3.4%)". Motion shows
 * the share of the zone that changed when the server recorded it, since its
 * confidence is capped at 100% for most movement.
 */
fun formatDetectionSummary(detections: List<Detection>): String =
    detections.joinToString(", ") { detection ->
        val fraction = detection.motionFraction
        if (fraction != null && isMotionLabel(detection.label)) {
            "${formatEventLabel(detection.label)} (${formatMotionFraction(fraction)})"
        } else {
            "${formatEventLabel(detection.label)} (${(detection.confidence * 100).roundToInt()}%)" +
                aiVerdictMark(detection.aiStatus) +
                // A phone has no hover to show what the detector said, so a
                // reclassified object names it: "Cat (55%) 🔄 was Dog".
                (detection.originalLabel?.takeIf { detection.aiStatus == "reclassified" && it.isNotBlank() }
                    ?.let { " was ${formatEventLabel(it)}" } ?: "")
        }
    }

/**
 * The AI's verdict on a detection as a short mark after it, as on the web
 * pages: ✓ confirmed, 🔄 reclassified, ✗ not there, ? could not tell; empty
 * when the AI has not judged it (or on servers without verdicts).
 */
fun aiVerdictMark(status: String?): String = when (status) {
    "confirmed" -> " ✓"
    "reclassified" -> " 🔄"
    "rejected" -> " ✗"
    "unsure" -> " ?"
    else -> ""
}
