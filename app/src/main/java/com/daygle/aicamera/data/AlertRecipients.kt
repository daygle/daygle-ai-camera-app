package com.daygle.aicamera.data

import com.daygle.aicamera.data.model.AppUser
import com.daygle.aicamera.data.model.EnrolledPerson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.util.Locale

/*
 * Whether each alert is emailed and pushed, and to whom, edited on the app's
 * Alerts screen with the same picker as the server's web Alerts page. Each
 * alert stores `email_enabled` and `email_recipients`, and the same for push;
 * a picked user is stored as `user:<id>` and the server resolves it to that
 * user's current email address or ntfy topic when it sends. Entries that reach nobody (an address that is not a user's, an
 * inactive or deleted user) are kept and shown so they can be unticked, never
 * dropped.
 *
 * The alerts live inside the server's whole camera config (`GET/PUT
 * /api/cameras`) and face rules. The app edits that JSON in place and changes
 * nothing but the delivery, recipient lists, times, schedules, cooldown and AI
 * Verify of the alerts it touches, and which people have alerts, so settings
 * the app doesn't model survive the round trip.
 */

enum class RecipientChannel { EMAIL, PUSH }

/**
 * Where an alert's recipients live: the cameras config, the face rules, or
 * the camera offline settings (`GET/PUT /api/settings/camera-offline`, which
 * keep email recipients under `recipients`).
 */
enum class AlertSource { CAMERAS, FACE_RULES, CAMERA_OFFLINE }

/**
 * One alert whose delivery and recipients can be changed. [path] leads from
 * the root array of [source] to the JSON object holding them.
 */
data class AlertTarget(
    val key: String,
    val source: AlertSource,
    val path: List<Any>,
    val title: String,
    val scope: String,
    val emailOn: Boolean,
    val pushOn: Boolean,
    val email: List<String>,
    val push: List<String>,
    /** What it detects, or its zone, is switched off, so it never goes off whatever is set here. */
    val inactive: Boolean = false,
    /** When it is sent, or null for whenever it goes off. */
    val window: Pair<String, String>? = null,
    /** When it can go off at all, or null for always. Only set here for a sound; for others it is set with what is detected. */
    val detected: Pair<String, String>? = null,
    /** How many seconds before it can go off again. Null for alerts that have none. */
    val cooldown: Double? = null,
    /** How many schedules its object has, this one included. 0 for alerts that have none. */
    val schedules: Int = 0,
    /** Null for alerts the vision model has nothing to check in. */
    val verify: AiVerify? = null,
    /** The enrolled person it is about. Null for unknown people, and alerts not about people. */
    val person: String? = null,
    /** It is about people, in a zone where the server doesn't look for faces. */
    val facesOff: Boolean = false,
) {
    /** Whether the server lets it have times. */
    val timed: Boolean get() = source == AlertSource.CAMERAS

    /** A sound, listened for by the camera as a whole and not in one of its zones. */
    val isSound: Boolean get() = "sound" in path

    /** The server takes equal times as none. */
    fun withWindow(times: Pair<String, String>?): AlertTarget = copy(window = times?.takeIf { it.first != it.second })

    /** Set when a sound is listened for. As [withWindow], equal times are none. */
    fun withListening(times: Pair<String, String>?): AlertTarget = copy(detected = times?.takeIf { it.first != it.second })

    val lastSchedule: Boolean get() = schedules > 0 && path.last() == schedules - 1

    /** A schedule nothing has been set on yet. */
    val blank: Boolean get() = !emailOn && !pushOn && email.isEmpty() && push.isEmpty() && window == null

    /** Whether this alert is set as in [other], whatever order those ticked are in. */
    fun sameAs(other: AlertTarget): Boolean =
        copy(email = other.email, push = other.push) == other &&
            email.toSet() == other.email.toSet() && push.toSet() == other.push.toSet()

    fun isOn(channel: RecipientChannel): Boolean = if (channel == RecipientChannel.EMAIL) emailOn else pushOn

    fun recipients(channel: RecipientChannel): List<String> = if (channel == RecipientChannel.EMAIL) email else push

    /** Camera offline has one switch for both channels. */
    fun withChannel(channel: RecipientChannel, on: Boolean): AlertTarget = when {
        source == AlertSource.CAMERA_OFFLINE -> copy(emailOn = on, pushOn = on)
        channel == RecipientChannel.EMAIL -> copy(emailOn = on)
        else -> copy(pushOn = on)
    }

    /**
     * Whether [channel] is on and yet reaches none of [users]. With nobody
     * ticked a push still goes to the shared topic, and a camera offline
     * email to the From address.
     */
    fun reachesNobody(channel: RecipientChannel, users: List<AppUser>): Boolean {
        val selected = recipients(channel)
        if (!isOn(channel)) return false
        if (selected.isEmpty()) return channel == RecipientChannel.EMAIL && source != AlertSource.CAMERA_OFFLINE
        return recipientOptions(selected, users, channel).none { !it.orphan && it.value in selected }
    }
}

/**
 * Whether the vision model must confirm an alert before it is sent. It is set
 * on the object rule at [path] in the cameras config, so every schedule of
 * that rule shares it.
 */
data class AiVerify(
    val path: List<Any>,
    val on: Boolean,
    /** Alerts at or above this confidence, from 0 to 1, are sent unchecked; 1 checks them all. */
    val skipAbove: Double,
    val schedules: Int,
)

/** One row of the picker; [value] is what is stored (`user:<id>` or an address). */
data class RecipientOption(val value: String, val name: String, val detail: String, val orphan: Boolean)

private val USER_REF = Regex("""^user:(\d+)$""", RegexOption.IGNORE_CASE)

internal fun userRecipientId(value: String): Int? = USER_REF.find(value.trim())?.groupValues?.get(1)?.toIntOrNull()

/** Recipients as stored: a list, or (face rules' email) a comma-separated string. */
internal fun recipientList(element: JsonElement?): List<String> {
    val raw = when (element) {
        is JsonArray -> element.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        is JsonPrimitive -> element.contentOrNull?.split(',').orEmpty()
        else -> emptyList()
    }
    return raw.map { it.trim() }.filter { it.isNotEmpty() }.map { entry ->
        userRecipientId(entry)?.let { "user:$it" } ?: entry
    }.distinctBy { it.lowercase(Locale.ROOT) }
}

private fun AppUser.contact(channel: RecipientChannel): String = when (channel) {
    RecipientChannel.EMAIL -> email?.trim()?.takeIf { '@' in it }.orEmpty()
    RecipientChannel.PUSH -> ntfyTopic?.trim().orEmpty()
}

/**
 * Show an old typed address as its user: an address that belongs to an active
 * user becomes that user's reference, so ticking and unticking work as for any
 * user. Only applied to what the picker shows and saves for an edited alert.
 */
internal fun toRecipientRefs(entries: List<String>, users: List<AppUser>): List<String> {
    val byEmail = users.filter { it.active && it.contact(RecipientChannel.EMAIL).isNotEmpty() }
        .associateBy({ it.contact(RecipientChannel.EMAIL).lowercase(Locale.ROOT) }, { "user:${it.id}" })
    return entries.map { byEmail[it.lowercase(Locale.ROOT)] ?: it }.distinctBy { it.lowercase(Locale.ROOT) }
}

/**
 * The picker rows: active users who can receive on [channel] (by name), then
 * anything [selected] that isn't one of them, flagged as an orphan.
 */
internal fun recipientOptions(
    selected: List<String>,
    users: List<AppUser>,
    channel: RecipientChannel,
): List<RecipientOption> {
    val noun = if (channel == RecipientChannel.EMAIL) "email" else "push"
    val options = users.filter { it.active && it.contact(channel).isNotEmpty() }
        .map { RecipientOption("user:${it.id}", it.displayName, it.contact(channel), orphan = false) }
        .sortedBy { it.name.lowercase(Locale.ROOT) }
        .toMutableList()
    val listed = options.map { it.value.lowercase(Locale.ROOT) }.toMutableSet()
    for (entry in selected) {
        if (!listed.add(entry.lowercase(Locale.ROOT))) continue
        val id = userRecipientId(entry)
        val user = id?.let { users.firstOrNull { u -> u.id == it } }
        val (name, detail) = when {
            id == null -> entry to "Not a user"
            user == null -> "Deleted user #$id" to "Gets no $noun"
            !user.active -> user.displayName to "Inactive, gets no $noun"
            else -> user.displayName to (if (channel == RecipientChannel.EMAIL) "No email address" else "No push topic")
        }
        options += RecipientOption(entry, name, detail, orphan = true)
    }
    return options
}

private fun JsonElement?.obj(): JsonObject? = this as? JsonObject
private fun JsonElement?.arr(): JsonArray? = this as? JsonArray
private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
private fun JsonObject.flag(key: String): Boolean =
    (this[key] as? JsonPrimitive)?.let { it.booleanOrNull ?: (it.contentOrNull == "true") } ?: false

/** On unless the server says otherwise, as rules and zones are. */
private val JsonObject.switchedOff: Boolean get() = "enabled" in this && !flag("enabled")

/** The server needs both times, and they must differ. */
private fun JsonObject.window(kind: String): Pair<String, String>? {
    val (start, end) = (str("${kind}_start") ?: return null) to (str("${kind}_end") ?: return null)
    return (start to end).takeIf { start != end }
}

private fun titleCase(value: String): String =
    value.split('_', ' ').filter { it.isNotEmpty() }.joinToString(" ") { it.replaceFirstChar(Char::uppercaseChar) }

private val BEHAVIOUR_ALERTS = listOf(
    "tripwire" to "Line Crossing",
    "co_presence" to "Co-presence",
    "loiter" to "Loitering",
    "time_of_day" to "Unusual Time",
    "activity_spike" to "Activity Spike",
    "ai_tags" to "AI Tags",
)

/** Behaviour alerts the user gives a name on the server. */
private val NAMED_BEHAVIOUR_ALERTS = setOf("tripwire", "co_presence")

/**
 * Every alert, in config order: camera offline first (when the server sent
 * its settings), then the camera config's alerts and the face rules.
 */
internal fun alertTargets(cameras: JsonArray, faceRules: JsonArray, cameraOffline: JsonObject? = null): List<AlertTarget> {
    val targets = mutableListOf<AlertTarget>()
    cameraOffline?.let { targets += cameraOfflineTarget(it) }
    val cameraNames = mutableMapOf<String, String>()
    val zoneNames = mutableMapOf<String, String>()
    val places = alertPlaces(cameras)
    fun add(
        source: AlertSource,
        path: List<Any>,
        holder: JsonObject,
        title: String,
        scope: String,
        emailOn: Boolean,
        pushOn: Boolean,
        inactive: Boolean,
        detected: Pair<String, String>? = null,
        schedules: Int = 0,
        verify: AiVerify? = null,
        person: String? = null,
        facesOff: Boolean = false,
    ) {
        targets += AlertTarget(
            key = source.name + path.joinToString("/", prefix = ":"),
            source = source, path = path, title = title, scope = scope,
            emailOn = emailOn, pushOn = pushOn,
            email = recipientList(holder["email_recipients"]),
            push = recipientList(holder["push_recipients"]),
            inactive = inactive,
            window = holder.window("notify").takeIf { source == AlertSource.CAMERAS },
            detected = detected,
            cooldown = (holder["cooldown_seconds"] as? JsonPrimitive)?.doubleOrNull,
            schedules = schedules,
            verify = verify,
            person = person,
            facesOff = facesOff,
        )
    }
    cameras.forEachIndexed { ci, cameraElement ->
        val camera = cameraElement.obj() ?: return@forEachIndexed
        val cameraName = camera.str("name") ?: camera.str("id") ?: "Camera ${ci + 1}"
        val cameraId = camera.str("id")
        cameraId?.let { cameraNames[it] = cameraName }
        val detection = camera["detection"].obj() ?: return@forEachIndexed
        detection["zones"].arr()?.forEachIndexed zones@{ zi, zoneElement ->
            val zone = zoneElement.obj() ?: return@zones
            val zoneName = zone.str("name") ?: "Zone ${zi + 1}"
            zone.str("id")?.let { zoneNames[it] = zoneName }
            val scope = "$cameraName · $zoneName"
            zone["object_rules"].arr()?.forEachIndexed rules@{ ri, ruleElement ->
                val rule = ruleElement.obj() ?: return@rules
                val label = titleCase(rule.str("label") ?: "Object")
                val schedules = rule["alert_schedules"].arr().orEmpty()
                val rulePath = listOf(ci, "detection", "zones", zi, "object_rules", ri)
                val verify = aiVerify(rule, rulePath, schedules.size)
                schedules.forEachIndexed sched@{ si, scheduleElement ->
                    val schedule = scheduleElement.obj() ?: return@sched
                    val title = if (schedules.size > 1) "$label · Schedule ${si + 1}" else label
                    add(
                        AlertSource.CAMERAS,
                        rulePath + listOf("alert_schedules", si),
                        schedule, title, scope, schedule.flag("email_enabled"), schedule.flag("push_enabled"),
                        inactive = zone.switchedOff || rule.switchedOff, detected = rule.window("active"),
                        schedules = schedules.size, verify = verify,
                    )
                }
            }
            for ((key, name) in BEHAVIOUR_ALERTS) {
                val rule = zone[key].obj() ?: continue
                add(
                    AlertSource.CAMERAS, listOf(ci, "detection", "zones", zi, key),
                    rule, rule.str("name")?.takeIf { key in NAMED_BEHAVIOUR_ALERTS } ?: name, scope,
                    rule.flag("email_enabled"), rule.flag("push_enabled"), inactive = zone.switchedOff || rule.switchedOff,
                )
            }
        }
        val sound = detection["sound"].obj()
        sound?.get("rules").arr()?.forEachIndexed sounds@{ ri, ruleElement ->
            val rule = ruleElement.obj() ?: return@sounds
            add(
                AlertSource.CAMERAS, listOf(ci, "detection", "sound", "rules", ri),
                rule, "Sound · " + (rule.str("name") ?: titleCase(rule.str("class") ?: "sound")), cameraName,
                rule.flag("email_enabled"), rule.flag("push_enabled"), inactive = sound?.switchedOff == true || rule.switchedOff,
                detected = rule.window("active"),
            )
        }
    }
    faceRules.forEachIndexed { fi, ruleElement ->
        val rule = ruleElement.obj() ?: return@forEachIndexed
        val camera = rule.str("camera_id")?.let { cameraNames[it] ?: it } ?: "All cameras"
        val zoneId = rule.str("zone_id")
        val place = places.firstOrNull { it.cameraId == rule.str("camera_id") && it.zoneId == zoneId }
        val zone = zoneId?.let { place?.zone ?: zoneNames[it] ?: it }
        add(
            AlertSource.FACE_RULES, listOf(fi),
            rule, "Person · " + (rule.str("name") ?: "Unknown"), listOfNotNull(camera, zone).joinToString(" · "),
            rule.flag("email_enabled"), rule.flag("push_enabled"), inactive = rule.switchedOff || place?.off == true,
            person = rule.str("person_id"), facesOff = place?.faces == false,
        )
    }
    return targets
}

/** A zone an alert for a person can be for. */
data class AlertPlace(
    val cameraId: String,
    val zoneId: String,
    val camera: String,
    val zone: String,
    val off: Boolean,
    /** Whether the server looks for faces here. */
    val faces: Boolean,
)

internal fun alertPlaces(cameras: JsonArray): List<AlertPlace> = cameras.flatMapIndexed { ci, element ->
    val camera = element.obj()
    val cameraId = camera?.str("id")
    val detection = camera?.get("detection").obj()
    val zones = detection?.get("zones").arr().orEmpty()
    // Once one zone has Faces on, the server drops the faces outside those that do.
    val scoped = zones.any { zone -> zone.obj()?.let { !it.switchedOff && it.detectsFaces } == true }
    zones.mapIndexedNotNull { zi, zoneElement ->
        val zone = zoneElement.obj()
        val zoneId = zone?.str("id")
        if (cameraId == null || zone == null || zoneId == null) return@mapIndexedNotNull null
        // Without any, a zone lets through whatever it isn't limited to something else by.
        val unlimited = !("monitor_objects" in zone && !zone.flag("monitor_objects")) &&
            zone["object_labels"].arr().isNullOrEmpty() && detection?.get("object_labels").arr().isNullOrEmpty()
        AlertPlace(
            cameraId, zoneId, camera.str("name") ?: cameraId, zone.str("name") ?: "Zone ${zi + 1}",
            off = zone.switchedOff, faces = zone.detectsFaces || (!scoped && unlimited),
        )
    }
}

private val JsonObject.detectsFaces: Boolean
    get() = this["object_rules"].arr().orEmpty().any { rule -> rule.obj()?.let { it.str("label")?.lowercase(Locale.ROOT) == "face" && !it.switchedOff } == true }

/** The server tells alerts for unknown people by their id alone. */
private const val UNKNOWN_PERSON = "_unknown"

/** Whether one of [faceRules] is already about [person] (null for unknown people) at [place], there alone or more widely. */
internal fun hasPersonAlert(faceRules: JsonArray, place: AlertPlace, person: EnrolledPerson?): Boolean = faceRules.any { element ->
    val rule = element.obj() ?: return@any false
    val unknown = rule.str("id").orEmpty().let { it == UNKNOWN_PERSON || it.startsWith("$UNKNOWN_PERSON:") }
    (rule.str("camera_id") ?: place.cameraId) == place.cameraId && (rule.str("zone_id") ?: place.zoneId) == place.zoneId &&
        if (person == null) unknown else !unknown && rule.str("person_id") == person.id.toString()
}

/**
 * [faceRules] with an alert for [person] (null for unknown people) at [place].
 * As on the web page it starts out sending nothing. The server drops an alert
 * whose id another has, so it gets its own.
 */
internal fun withPersonAlert(faceRules: JsonArray, place: AlertPlace, person: EnrolledPerson?): JsonArray {
    val ids = faceRules.mapNotNull { it.obj()?.str("id") }.toSet()
    val id = if (person == null) "$UNKNOWN_PERSON:${place.cameraId}:${place.zoneId}" else "zone:${place.zoneId}:person:${person.id}"
    val added = mapOf(
        "id" to JsonPrimitive(generateSequence(2) { it + 1 }.map { "$id-$it" }.let { sequenceOf(id) + it }.first { it !in ids }),
        "person_id" to JsonPrimitive(person?.id?.toString()),
        "name" to JsonPrimitive(person?.name ?: "Unknown Person"),
        "enabled" to JsonPrimitive(true),
        "email_enabled" to JsonPrimitive(false),
        "push_enabled" to JsonPrimitive(false),
        "email_recipients" to JsonPrimitive(""),
        "push_recipients" to JsonArray(emptyList()),
        "min_confidence" to JsonNull,
        "camera_id" to JsonPrimitive(place.cameraId),
        "zone_id" to JsonPrimitive(place.zoneId),
    )
    return JsonArray(faceRules + JsonObject(added))
}

/** Null for motion and faces, which the model doesn't check, and on servers without AI Verify. */
private fun aiVerify(rule: JsonObject, path: List<Any>, schedules: Int): AiVerify? {
    if ("ai_verify" !in rule || rule.str("label")?.lowercase(Locale.ROOT) in setOf("motion", "face")) return null
    val skipAbove = (rule["ai_verify_skip_above"] as? JsonPrimitive)?.doubleOrNull ?: 1.0
    return AiVerify(path, rule.flag("ai_verify"), skipAbove, schedules)
}

/** The camera offline alert: one for all cameras, on or off as a whole. */
internal fun cameraOfflineTarget(settings: JsonObject): AlertTarget {
    val enabled = settings.flag("enabled")
    return AlertTarget(
        key = AlertSource.CAMERA_OFFLINE.name,
        source = AlertSource.CAMERA_OFFLINE,
        path = emptyList(),
        title = "Camera Offline",
        scope = "All cameras",
        emailOn = enabled,
        pushOn = enabled,
        email = recipientList(settings["recipients"]),
        push = recipientList(settings["push_recipients"]),
    )
}

/**
 * The camera offline [settings] as [target] has them. The server rebuilds
 * these settings from the whole body it is sent, so everything else (the
 * delay) goes back exactly as read.
 */
internal fun withOfflineAlert(settings: JsonObject, target: AlertTarget): JsonObject =
    JsonObject(
        settings + mapOf(
            "enabled" to JsonPrimitive(target.emailOn),
            "recipients" to JsonArray(target.email.map { JsonPrimitive(it) }),
            "push_recipients" to JsonArray(target.push.map { JsonPrimitive(it) }),
        ),
    )

/**
 * [root] with the delivery, recipients, times and cooldown of the alert
 * [target] is about as [target] has them. Face rules store email recipients as a comma-separated
 * string, as the server expects.
 */
internal fun withAlert(root: JsonArray, target: AlertTarget): JsonArray {
    val email: JsonElement = if (target.source == AlertSource.FACE_RULES) {
        JsonPrimitive(target.email.joinToString(", "))
    } else {
        JsonArray(target.email.map { JsonPrimitive(it) })
    }
    return withValues(
        root,
        target.path,
        buildMap {
            put("email_enabled", JsonPrimitive(target.emailOn))
            put("push_enabled", JsonPrimitive(target.pushOn))
            put("email_recipients", email)
            put("push_recipients", JsonArray(target.push.map { JsonPrimitive(it) }))
            if (target.timed) {
                put("notify_start", JsonPrimitive(target.window?.first))
                put("notify_end", JsonPrimitive(target.window?.second))
            }
            if (target.isSound) {
                put("active_start", JsonPrimitive(target.detected?.first))
                put("active_end", JsonPrimitive(target.detected?.second))
            }
            target.cooldown?.let { put("cooldown_seconds", if (it % 1.0 == 0.0) JsonPrimitive(it.toLong()) else JsonPrimitive(it)) }
        },
    )
}

/** The [cameras] config with AI Verify as [verify] has it. */
internal fun withAiVerify(cameras: JsonArray, verify: AiVerify): JsonArray =
    withValues(cameras, verify.path, mapOf("ai_verify" to JsonPrimitive(verify.on), "ai_verify_skip_above" to JsonPrimitive(verify.skipAbove)))

/**
 * [cameras] with another schedule for the object of [target], after those it
 * has. As on the web page it starts out sending nothing.
 */
internal fun withAddedSchedule(cameras: JsonArray, target: AlertTarget, now: Long): JsonArray =
    withElement(cameras, target.path.dropLast(1)) { schedules ->
        val added = mapOf(
            "id" to JsonPrimitive("schedule-$now"),
            "email_enabled" to JsonPrimitive(false),
            "push_enabled" to JsonPrimitive(false),
            "email_recipients" to JsonArray(emptyList()),
            "push_recipients" to JsonArray(emptyList()),
            "notify_start" to JsonNull,
            "notify_end" to JsonNull,
        )
        JsonArray((schedules as JsonArray) + JsonObject(added))
    }

/** [cameras] without the schedule [target]. The server gives an object without any a blank one. */
internal fun withoutSchedule(cameras: JsonArray, target: AlertTarget): JsonArray =
    withElement(cameras, target.path.dropLast(1)) { schedules ->
        JsonArray((schedules as JsonArray).filterIndexed { index, _ -> index != target.path.last() })
    }

/** [root] with [values] set on the object at [path]. */
private fun withValues(root: JsonArray, path: List<Any>, values: Map<String, JsonElement>): JsonArray =
    withElement(root, path) { JsonObject((it as JsonObject) + values) }

/** [root] with the element at [path] as [change] makes it. */
private fun withElement(root: JsonArray, path: List<Any>, change: (JsonElement) -> JsonElement): JsonArray {
    fun update(element: JsonElement, rest: List<Any>): JsonElement {
        if (rest.isEmpty()) return change(element)
        return when (val step = rest.first()) {
            is Int -> JsonArray((element as JsonArray).mapIndexed { i, child -> if (i == step) update(child, rest.drop(1)) else child })
            is String -> JsonObject((element as JsonObject).mapValues { (key, child) -> if (key == step) update(child, rest.drop(1)) else child })
            else -> error("Bad path step $step")
        }
    }
    return update(root, path) as JsonArray
}

/** The `cameras` array of `GET /api/cameras`, or the `rules` array of the face rules. */
internal fun JsonObject.arrayAt(key: String): JsonArray = (this[key] as? JsonArray) ?: JsonArray(emptyList())

/** What the Alerts screen edits: the users to pick from, and the raw configs. */
data class AlertConfig(
    val users: List<AppUser>,
    val cameras: JsonArray,
    val faceRules: JsonArray,
    /** Null when the server didn't send them; the screen then leaves them out. */
    val cameraOffline: JsonObject? = null,
    /** Who can have an alert. Null when the server didn't say; the screen then adds none. */
    val people: List<EnrolledPerson>? = null,
) {
    /** With the alert [target] is about as [target] has it, AI Verify aside. */
    fun with(target: AlertTarget): AlertConfig = when (target.source) {
        AlertSource.CAMERAS -> copy(cameras = withAlert(cameras, target))
        AlertSource.FACE_RULES -> copy(faceRules = withAlert(faceRules, target))
        AlertSource.CAMERA_OFFLINE -> copy(cameraOffline = cameraOffline?.let { withOfflineAlert(it, target) })
    }
}

/**
 * Every alert of [config] as the Alerts screen shows it: old typed email
 * addresses that belong to a user show (and save) as that user.
 */
internal fun displayTargets(config: AlertConfig): List<AlertTarget> =
    alertTargets(config.cameras, config.faceRules, config.cameraOffline).map { it.copy(email = toRecipientRefs(it.email, config.users)) }

/** Whether the server can send on [channel] at all, from its [settings] for that channel. */
internal fun canDeliver(channel: RecipientChannel, settings: JsonObject): Boolean {
    val needed = if (channel == RecipientChannel.EMAIL) listOf("host", "from_address") else listOf("server_url", "topic")
    return settings.flag("enabled") && needed.all { settings.str(it) != null }
}

/** Whether the server can tell people apart, or tell that it doesn't know one, from its face recognition [settings]. */
internal fun canRecognize(settings: JsonObject): Boolean = settings.flag("enabled") && settings.flag("model_loaded")
