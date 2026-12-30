package com.daygle.aicamera.data

import com.daygle.aicamera.data.model.SoundClass
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.round

/*
 * Which sounds a camera listens for. The server replaces all of a camera's
 * sound settings with what it is sent, so they are kept as the JSON they came
 * as: each sound's alerts and times, and anything newer than this app, go back
 * exactly as they were.
 */

/** One sound a camera was set up to listen for. It keeps its settings while it is off. */
data class SoundRule(val json: JsonObject) {
    val sound: String get() = (json["class"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    val enabled: Boolean get() = json.flag("enabled", false)
    val records: Boolean get() = json.flag("record_on_detect", true)
    val confidence: Double? get() = (json["confidence_threshold"] as? JsonPrimitive)?.doubleOrNull

    fun withEnabled(enabled: Boolean) = SoundRule(json.with("enabled", JsonPrimitive(enabled)))

    fun withRecords(records: Boolean) = SoundRule(json.with("record_on_detect", JsonPrimitive(records)))

    /** Entering the stored number again changes nothing. */
    fun withConfidence(confidence: Double) =
        if (confidence == this.confidence) this else SoundRule(json.with("confidence_threshold", JsonPrimitive(confidence)))

    companion object {
        /** A new rule as the web page makes one: listened for and recorded, with no alerts yet. */
        fun new(sound: SoundClass) = SoundRule(
            JsonObject(
                mapOf(
                    "class" to JsonPrimitive(sound.id),
                    "name" to JsonPrimitive(sound.displayName),
                    "enabled" to JsonPrimitive(true),
                    "record_on_detect" to JsonPrimitive(true),
                    "confidence_threshold" to JsonPrimitive(sound.threshold),
                    "cooldown_seconds" to JsonPrimitive(sound.cooldown),
                ),
            ),
        )
    }
}

private const val INTERVAL = "detection_interval_seconds"

/** A camera's `detection.sound`. */
data class CameraSounds(val json: JsonObject) {
    /** Whether the camera is listened to at all. */
    val enabled: Boolean get() = json.flag("enabled", false)

    /** Seconds between two checks for sounds. Null when the server doesn't let it be set. */
    val interval: Double? get() = (json[INTERVAL] as? JsonPrimitive)?.doubleOrNull

    val rules: List<SoundRule> get() = json.arrayAt("rules").mapNotNull { (it as? JsonObject)?.let(::SoundRule) }

    fun rule(sound: String): SoundRule? = rules.firstOrNull { it.sound == sound }

    /** As precise as the server stores it. Entering the stored number again changes nothing. */
    fun withInterval(seconds: Double): CameraSounds {
        val rounded = round(seconds * 1000) / 1000
        return if (rounded == interval) this else CameraSounds(json.with(INTERVAL, JsonPrimitive(rounded)))
    }

    fun withEnabled(enabled: Boolean) = CameraSounds(json.with("enabled", JsonPrimitive(enabled)))

    /** With [rule] in place of the one for the same sound, or after the others. */
    fun withRule(rule: SoundRule): CameraSounds =
        withRules(if (rule(rule.sound) == null) rules + rule else rules.map { if (it.sound == rule.sound) rule else it })

    fun withoutRule(sound: String) = withRules(rules.filter { it.sound != sound })

    private fun withRules(rules: List<SoundRule>) = CameraSounds(json.with("rules", JsonArray(rules.map { it.json })))
}

data class ListeningCamera(
    val id: String,
    val name: String,
    val sounds: CameraSounds,
    /** Whether it has a stream, which is where the sound comes from. */
    val streams: Boolean = true,
)

/** One camera of the server's config, or null without an id. */
internal fun listeningCamera(camera: JsonObject): ListeningCamera? {
    fun text(key: String) = (camera[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
    val id = text("id").ifEmpty { return null }
    val sounds = (camera["detection"] as? JsonObject)?.get("sound") as? JsonObject
    return ListeningCamera(
        id = id,
        name = text("name").ifEmpty { id },
        sounds = CameraSounds(sounds ?: JsonObject(emptyMap())),
        streams = text("stream_url").isNotEmpty() || text("host").isNotEmpty(),
    )
}

/** The change to send for a camera. The server keeps its other settings. */
internal fun soundsBody(sounds: CameraSounds): JsonObject =
    JsonObject(mapOf("detection" to JsonObject(mapOf("sound" to sounds.json))))

/**
 * The sounds to send when [base] was [edited] here while the server now has
 * [server]: only what was changed here changes there, so an alert someone set
 * up meanwhile is kept. Null when the same thing was changed in both places.
 */
internal fun mergeSounds(base: CameraSounds, edited: CameraSounds, server: CameraSounds): CameraSounds? {
    if (server == base) return edited
    val (was, mine, now) = listOf(base, edited, server).map { sounds ->
        val rules = sounds.rules.associateBy { it.sound }
        if (rules.size != sounds.rules.size) return null
        rules
    }
    var merged = CameraSounds(merge(base.json, edited.json, server.json, except = "rules") ?: return null)
    for (sound in was.keys + mine.keys) {
        val (before, here, there) = listOf(was[sound], mine[sound], now[sound])
        when {
            here == before || here == there -> Unit
            there == before -> merged = if (here == null) merged.withoutRule(sound) else merged.withRule(here)
            before == null || here == null || there == null -> return null
            else -> merged = merged.withRule(SoundRule(merge(before.json, here.json, there.json) ?: return null))
        }
    }
    return merged
}

/** [now] with the values that differ between [was] and [mine], or null when they were changed there too. */
private fun merge(was: JsonObject, mine: JsonObject, now: JsonObject, except: String? = null): JsonObject? {
    val changed = (was.keys + mine.keys).filter { it != except && mine[it] != was[it] && mine[it] != now[it] }
    if (changed.any { now[it] != was[it] }) return null
    return JsonObject(now + changed.mapNotNull { key -> mine[key]?.let { key to it } })
}

/** Whether [server] has everything that this screen changes as [sent]. */
internal fun soundsSaved(sent: CameraSounds, server: CameraSounds): Boolean {
    fun shown(sounds: CameraSounds) =
        Triple(sounds.enabled, sounds.interval, sounds.rules.map { listOf(it.sound, it.enabled, it.records, it.confidence) }.toSet())
    return shown(sent) == shown(server)
}

/** How saving a camera's sounds went when the server answered. */
sealed interface SoundsSave {
    data class Saved(val camera: ListeningCamera) : SoundsSave

    /** The same setting was changed elsewhere since it was read. Nothing was saved. */
    data object ChangedElsewhere : SoundsSave

    /** The camera is gone. Saving would have created it again, without its stream. */
    data object CameraGone : SoundsSave
}

private fun JsonObject.flag(key: String, default: Boolean): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull ?: default
private fun JsonObject.with(key: String, value: JsonElement) = JsonObject(this + (key to value))
