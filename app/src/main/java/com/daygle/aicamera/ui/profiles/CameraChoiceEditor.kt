package com.daygle.aicamera.ui.profiles

import com.daygle.aicamera.data.model.ProfiledCamera
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.math.RoundingMode

internal data class Coordinates(val latitude: Double, val longitude: Double) {
    /** As maps show them, and as [parse] reads them. */
    override fun toString(): String = "${plain(latitude)}, ${plain(longitude)}"

    companion object {
        private val SEPARATOR = Regex("""\s*,\s*|\s+""")

        /** Reads "latitude, longitude", as copied from a map. Null when it is not a place. */
        fun parse(text: String): Coordinates? {
            // Some keyboards and pages write a real minus sign.
            val parts = text.trim().replace('\u2212', '-').split(SEPARATOR)
            if (parts.size != 2) return null
            val latitude = degrees(parts[0], 90) ?: return null
            val longitude = degrees(parts[1], 180) ?: return null
            return Coordinates(latitude, longitude)
        }

        /** Rounded as the server stores it. */
        private fun degrees(text: String, limit: Int): Double? = text.toBigDecimalOrNull()
            ?.takeIf { it.abs() <= BigDecimal(limit) }
            ?.setScale(6, RoundingMode.HALF_EVEN)?.toDouble()

        private fun plain(value: Double) = BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()
    }
}

/** Null unless the camera has both coordinates, which is all the server uses. */
internal val ProfiledCamera.location: Coordinates?
    get() = latitude?.let { lat -> longitude?.let { Coordinates(lat, it) } }

/**
 * What switches the camera between Day and Night, as the server applies it:
 * always the sun when the camera has a location, and never without one.
 */
internal val ProfiledCamera.source: String
    get() = when {
        location != null -> "solar"
        choice.source == "solar" -> "manual"
        else -> choice.source
    }

/** The camera that is open, with what has been chosen for it so far. */
internal data class CameraChoiceEditor(
    val camera: ProfiledCamera,
    val dayProfileId: String? = camera.choice.dayProfileId,
    val nightProfileId: String? = camera.choice.nightProfileId,
    val active: String = camera.choice.active,
    val source: String = camera.source,
    val dayStart: String = camera.choice.dayStart,
    val nightStart: String = camera.choice.nightStart,
    val timezone: String = camera.timezone,
    val location: Coordinates? = camera.location,
) {
    /** Switched by hand, so [active] can be changed; otherwise the server would switch it back. */
    val manual: Boolean get() = source == "manual"

    /** Switched at [dayStart] and [nightStart]: always, or when the camera's night mode can't be read. */
    val usesTimes: Boolean get() = source == "schedule" || source == "onvif"

    /** Any other switching only works without a location, so saving it removes the camera's. */
    val removesLocation: Boolean get() = source != "solar" && camera.location != null

    fun profileId(mode: String): String? = if (mode == "night") nightProfileId else dayProfileId

    fun withProfile(mode: String, id: String?): CameraChoiceEditor =
        if (mode == "night") copy(nightProfileId = id) else copy(dayProfileId = id)

    fun start(mode: String): String = if (mode == "night") nightStart else dayStart

    fun withStart(mode: String, time: String): CameraChoiceEditor =
        if (mode == "night") copy(nightStart = time) else copy(dayStart = time)

    /**
     * What to send. Only what differs, so that a change made elsewhere
     * meanwhile is not undone, and only what the chosen switching uses.
     */
    fun changes(): JsonObject = JsonObject(buildMap {
        val profiles = profileChanges()
        if (profiles.isNotEmpty()) put("detection_profiles", JsonObject(profiles))
        if (!manual && timezone != camera.timezone) put("timezone", JsonPrimitive(timezone))
        val place = location.takeIf { source == "solar" }
        if (place != camera.location) {
            put("latitude", place?.let { JsonPrimitive(it.latitude) } ?: JsonNull)
            put("longitude", place?.let { JsonPrimitive(it.longitude) } ?: JsonNull)
        }
    })

    private fun profileChanges(): Map<String, JsonElement> = buildMap {
        val stored = camera.choice
        if (dayProfileId != stored.dayProfileId) put("day_preset_id", JsonPrimitive(dayProfileId))
        if (nightProfileId != stored.nightProfileId) put("night_preset_id", JsonPrimitive(nightProfileId))
        if (switchingChanged) put("source", JsonPrimitive(source))
        // The server may have switched since; from now on it stays on the one shown.
        if (manual && (switchingChanged || active != stored.active)) put("active", JsonPrimitive(active))
        if (usesTimes) {
            if (dayStart != stored.dayStart) put("day_start", JsonPrimitive(dayStart))
            if (nightStart != stored.nightStart) put("night_start", JsonPrimitive(nightStart))
        }
    }

    private val switchingChanged: Boolean get() = source != camera.source

    val changed: Boolean get() = changes().isNotEmpty()

    /** The sun can't be followed without a location. */
    val canSave: Boolean get() = changed && (source != "solar" || location != null)
}
