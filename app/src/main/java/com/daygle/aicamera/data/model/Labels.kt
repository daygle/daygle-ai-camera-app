package com.daygle.aicamera.data.model

import java.util.Locale

private val SOUND_CLASS_IDS = setOf(
    "cat_meow", "dog_bark", "glass_breaking", "smoke_alarm",
    "baby_crying", "doorbell", "car_alarm", "loud_bang"
)

// Labels are server identifiers, so they are lowercased with Locale.ROOT: in a
// Turkish locale "MOTION" would otherwise become "motıon" and match nothing.

/** Returns true if the label identifies a sound category. */
fun isSoundLabel(label: String?): Boolean {
    val normalized = label?.trim()?.lowercase(Locale.ROOT)?.replace(" ", "_") ?: return false
    return normalized in SOUND_CLASS_IDS || normalized.contains("sound")
}

/** The id of the first sound among [labels] (`dog_bark`), which the server keeps its colour under; null when none is. */
fun soundId(labels: Iterable<String?>): String? =
    labels.firstNotNullOfOrNull { label ->
        label?.trim()?.lowercase(Locale.ROOT)?.replace(" ", "_")?.takeIf(SOUND_CLASS_IDS::contains)
    }

/** The first object among [labels] (`person`), as the server keys its colour; null when none is. */
fun objectId(labels: Iterable<String?>): String? = labels.firstOrNull(::isObjectLabel)?.trim()?.lowercase(Locale.ROOT)

/**
 * What the colour of an item goes by: the sound or object it is called after,
 * the first of [named], or the server's reserved `motion` label. Null when
 * [named] has none.
 */
fun colorLabel(named: List<String?>, isSound: Boolean, isMotion: Boolean): String? = when {
    isSound -> soundId(named)
    isMotion -> "motion"
    else -> objectId(named)
}

/** Returns true if the label identifies a motion detection. */
fun isMotionLabel(label: String?): Boolean {
    val normalized = label?.trim()?.lowercase(Locale.ROOT)?.replace(" ", "_") ?: return false
    return normalized.contains("motion") || normalized.contains("movement")
}

/** Trigger words that name no object. */
val GENERIC_TRIGGER_LABELS = setOf("motion", "alert", "human", "object", "none", "off", "continuous")

/** Returns true if the label names an object (person, cat), not a sound, motion or a trigger word. */
fun isObjectLabel(label: String?): Boolean {
    val normalized = label?.trim()?.lowercase(Locale.ROOT) ?: return false
    return normalized.isNotEmpty() && normalized !in GENERIC_TRIGGER_LABELS &&
        !isMotionLabel(normalized) && !isSoundLabel(normalized)
}
