package com.daygle.aicamera.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import java.util.Locale
import kotlin.math.round

/*
 * A camera's zones: the areas of its picture that are watched, and what is
 * detected in each. The server replaces all of a camera's zones with what it
 * is sent, and drops whatever is left out, so zones are kept as the JSON they
 * came as. Alerts, line crossing and anything newer than this app go back
 * exactly as they were.
 */

/** A place on the picture, from 0,0 (top left) to 1,1 (bottom right). */
data class ZonePoint(val x: Double, val y: Double) {
    /** On the picture, and as precise as the server stores it. */
    fun normalized() = ZonePoint(fourDecimals(x.coerceIn(0.0, 1.0)), fourDecimals(y.coerceIn(0.0, 1.0)))
}

private fun fourDecimals(value: Double): Double = round(value * 10_000) / 10_000

/** A rectangle on the picture where one [label] is ignored, set from AI Insights. */
data class IgnoredSpot(val label: String, val x: Double, val y: Double, val width: Double, val height: Double) {
    val center: ZonePoint get() = ZonePoint(x + width / 2, y + height / 2)
}

/** The line of a zone's line crossing alert. */
data class ZoneLine(val from: ZonePoint, val to: ZonePoint)

data class ZonedCamera(val id: String, val name: String, val zones: List<Zone>)

/** What a [Zone] can hold that is only set up on the web Zones page. */
private val WEB_ONLY_RULES = listOf(
    "tripwire" to "Line Crossing",
    "co_presence" to "Co-presence",
    "loiter" to "Loitering",
    "time_of_day" to "Unusual Time",
    "activity_spike" to "Activity Spike",
    "ai_tags" to "AI Tags",
)

data class Zone(val json: JsonObject) {
    val id: String get() = json.text("id")
    val name: String get() = json.text("name").ifEmpty { "Zone" }

    /** The server skips a zone that is off: nothing in it is detected, recorded or alerted on. */
    val enabled: Boolean get() = json.flag("enabled", true)

    val points: List<ZonePoint> get() = (json["points"] as? JsonArray).orEmpty().mapNotNull(::point)

    val rules: List<ZoneRule> get() = (json["object_rules"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::ZoneRule) }

    val ignoredSpots: List<IgnoredSpot>
        get() = (json["ignore_areas"] as? JsonArray).orEmpty().mapNotNull { element ->
            val spot = element as? JsonObject ?: return@mapNotNull null
            val (x, y, width, height) = listOf("x", "y", "width", "height").map { spot.number(it) ?: return@mapNotNull null }
            IgnoredSpot(spot.text("label"), x, y, width, height)
        }

    val line: ZoneLine?
        get() = (json["tripwire"] as? JsonObject)?.let { ZoneLine(point(it["a"]) ?: return null, point(it["b"]) ?: return null) }

    /** The names of the rules in this zone that the app keeps but can't change. */
    val webOnlyRules: List<String> get() = WEB_ONLY_RULES.filter { json[it.first] is JsonObject }.map { it.second }

    val coversPicture: Boolean get() = points.size == 4 && points.toSet() == FULL_PICTURE.toSet()

    fun withName(name: String) = with("name", JsonPrimitive(name.trim()))

    fun withEnabled(enabled: Boolean) = with("enabled", JsonPrimitive(enabled))

    fun withPoints(points: List<ZonePoint>): Zone {
        val normalized = points.map { it.normalized() }
        return if (normalized == this.points) this else with("points", pointsJson(normalized))
    }

    fun withRules(rules: List<ZoneRule>) = with("object_rules", JsonArray(rules.map { it.json }))

    fun withRule(index: Int, rule: ZoneRule) = withRules(rules.mapIndexed { i, old -> if (i == index) rule else old })

    fun withoutSpot(index: Int) = with("ignore_areas", JsonArray((json["ignore_areas"] as JsonArray).filterIndexed { i, _ -> i != index }))

    /** Whether [point] is inside the zone, as the server decides it for the middle of a detection. */
    fun contains(point: ZonePoint): Boolean {
        val corners = points
        var inside = false
        var previous = corners.lastOrNull() ?: return false
        for (corner in corners) {
            if ((corner.y > point.y) != (previous.y > point.y) &&
                point.x < (previous.x - corner.x) * (point.y - corner.y) / (previous.y - corner.y) + corner.x
            ) {
                inside = !inside
            }
            previous = corner
        }
        return inside
    }

    private fun with(key: String, value: JsonElement) = Zone(JsonObject(json + (key to value)))

    companion object {
        val FULL_PICTURE = listOf(ZonePoint(0.0, 0.0), ZonePoint(1.0, 0.0), ZonePoint(1.0, 1.0), ZonePoint(0.0, 1.0))

        /** A new zone as the web page makes one. It detects nothing until it is given rules. */
        fun new(points: List<ZonePoint>, others: List<Zone>, now: Long): Zone {
            val names = others.map { it.name }.toSet()
            val number = generateSequence(others.size + 1) { it + 1 }.first { "Zone $it" !in names }
            return Zone(
                JsonObject(
                    mapOf(
                        "id" to JsonPrimitive("zone-$now"),
                        "name" to JsonPrimitive("Zone $number"),
                        "points" to pointsJson(points.map { it.normalized() }),
                        "enabled" to JsonPrimitive(true),
                        "object_rules" to JsonArray(emptyList()),
                    ),
                ),
            )
        }

        private fun pointsJson(points: List<ZonePoint>) =
            JsonArray(points.map { JsonObject(mapOf("x" to JsonPrimitive(it.x), "y" to JsonPrimitive(it.y))) })

        private fun point(element: JsonElement?): ZonePoint? =
            (element as? JsonObject)?.let { ZonePoint(it.number("x") ?: return null, it.number("y") ?: return null) }
    }
}

internal const val MOTION = "motion"
internal const val FACE = "face"

/** One thing a zone detects: an object or group of objects, [MOTION], or a [FACE]. */
data class ZoneRule(val json: JsonObject) {
    val label: String get() = json.text("label").lowercase(Locale.ROOT)
    val isObject: Boolean get() = label != MOTION && label != FACE
    val enabled: Boolean get() = json.flag("enabled", true)
    val records: Boolean get() = json.flag("record_on_detect", true)
    val minConfidence: Double get() = json.number("min_confidence") ?: if (label == FACE) 0.45 else 0.5
    val maxConfidence: Double get() = json.number("max_confidence") ?: 1.0

    /** The share of the zone that must change for motion to count. */
    val motionTrigger: Double get() = json.number("trigger_fraction") ?: DEFAULT_MOTION_TRIGGER

    /** How many motion checks in a row must see it. */
    val motionChecks: Int get() = (json["confirm_cycles"] as? JsonPrimitive)?.intOrNull ?: DEFAULT_MOTION_CHECKS

    /** When it is detected, or null for always. The server needs both times, and they must differ. */
    val window: Pair<String, String>?
        get() = (json.text("active_start") to json.text("active_end"))
            .takeIf { (start, end) -> start.isNotEmpty() && end.isNotEmpty() && start != end }

    /** Whether any of its alerts is emailed or pushed. */
    val alerts: Boolean
        get() = (json["alert_schedules"] as? JsonArray).orEmpty()
            .any { it is JsonObject && (it.flag("email_enabled", false) || it.flag("push_enabled", false)) }

    /** Size and shape limits that are set. */
    val limits: Int get() = BOX_LIMITS.count { number(it) != null }

    fun number(key: String): Double? = json.number(key)

    fun withFlag(key: String, value: Boolean) = with(mapOf(key to JsonPrimitive(value)))

    fun withWindow(start: String?, end: String?) = with(mapOf("active_start" to JsonPrimitive(start), "active_end" to JsonPrimitive(end)))

    /** [value] under [key], or no limit for null. Entering the stored number again changes nothing. */
    fun withNumber(key: String, value: Double?): ZoneRule {
        if (value == json.number(key)) return this
        val changed = with(mapOf(key to if (value == null) JsonNull else JsonPrimitive(value)))
        // The server raises a maximum below its minimum, so show that at once.
        val (min, max) = MIN_MAX.firstOrNull { key == it.first || key == it.second } ?: return changed
        val low = changed.number(min) ?: return changed
        val high = changed.number(max) ?: return changed
        return if (high < low) changed.with(mapOf(max to JsonPrimitive(low))) else changed
    }

    fun withMotionChecks(checks: Int) = with(mapOf("confirm_cycles" to JsonPrimitive(checks)))

    private fun with(values: Map<String, JsonElement>) = ZoneRule(JsonObject(json + values))

    companion object {
        const val DEFAULT_MOTION_TRIGGER = 0.02
        const val DEFAULT_MOTION_CHECKS = 2
        private val MIN_MAX = listOf(
            "min_box_area" to "max_box_area",
            "min_aspect_ratio" to "max_aspect_ratio",
            "min_confidence" to "max_confidence",
        )
        private val BOX_LIMITS = listOf("min_box_area", "max_box_area", "min_aspect_ratio", "max_aspect_ratio")

        /** A new rule as the web page makes one: detected and recorded, with no alerts yet. */
        fun new(label: String, now: Long): ZoneRule {
            val motion = label == MOTION
            return ZoneRule(
                JsonObject(
                    buildMap {
                        put("id", JsonPrimitive("${label.replace(' ', '-')}-$now"))
                        put("label", JsonPrimitive(label))
                        put("enabled", JsonPrimitive(true))
                        put("record_on_detect", JsonPrimitive(true))
                        put("min_confidence", JsonPrimitive(if (motion) 0.0 else if (label == FACE) 0.45 else 0.5))
                        put("max_confidence", JsonPrimitive(1.0))
                        if (motion) {
                            put("trigger_fraction", JsonPrimitive(DEFAULT_MOTION_TRIGGER))
                            put("confirm_cycles", JsonPrimitive(DEFAULT_MOTION_CHECKS))
                        }
                    },
                ),
            )
        }
    }
}

private fun JsonObject.text(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
private fun JsonObject.number(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull
private fun JsonObject.flag(key: String, default: Boolean): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull ?: default

/** One camera of the server's config, or null without an id. */
internal fun zonedCamera(camera: JsonObject): ZonedCamera? {
    val id = camera.text("id").ifEmpty { return null }
    val zones = ((camera["detection"] as? JsonObject)?.get("zones") as? JsonArray).orEmpty()
    return ZonedCamera(id, camera.text("name").ifEmpty { id }, zones.mapNotNull { (it as? JsonObject)?.let(::Zone) })
}

/** The change to send for a camera. The server keeps its other settings. */
internal fun zonesBody(zones: List<Zone>): JsonObject =
    JsonObject(mapOf("detection" to JsonObject(mapOf("zones" to JsonArray(zones.map { it.json })))))

/**
 * The zones to send when a camera whose zones were [base] was [edited] here
 * while the server now has [server]: zones changed only there (such as a
 * recipient or an ignored spot) stay as the server has them. Null when the
 * same zone was changed in both places.
 */
internal fun mergeZones(base: List<Zone>, edited: List<Zone>, server: List<Zone>): List<Zone>? {
    if (server == base) return edited
    val (was, mine, now) = listOf(base, edited, server).map { zones ->
        zones.associateBy { it.id }.also { if (it.size != zones.size) return null }
    }
    if (was.keys.any { mine[it] != was[it] && now[it] != was[it] && mine[it] != now[it] }) return null
    val kept = server.mapNotNull { if (it.id !in was || mine[it.id] == was[it.id]) it else mine[it.id] }
    return kept + edited.filter { it.id !in was && it.id !in now }
}

/**
 * Whether [server] shows that [sent] was saved over [before]. The server
 * tidies what it stores, so each zone this save changed must be changed there
 * too; one changed elsewhere meanwhile says nothing about this save.
 */
internal fun zonesSaved(before: List<Zone>, sent: List<Zone>, server: List<Zone>): Boolean {
    val (was, mine, now) = listOf(before, sent, server).map { zones -> zones.associateBy { it.id } }
    // Zones that share an id can't be told apart.
    if (was.size != before.size || mine.size != sent.size) return false
    val changed = (was.keys + mine.keys).filter { was[it] != mine[it] }
    return changed.all { if (it in mine) it in now && now[it] != was[it] else it !in now }
}

/** How saving a camera's zones went when the server answered. */
sealed interface ZoneSave {
    data class Saved(val camera: ZonedCamera) : ZoneSave

    /** The same zone was changed elsewhere since it was read. Nothing was saved. */
    data object ChangedElsewhere : ZoneSave

    /** The camera is gone. Saving would have created it again, without its stream. */
    data object CameraGone : ZoneSave
}
