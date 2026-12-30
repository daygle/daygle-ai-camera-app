package com.daygle.aicamera.data

import com.daygle.aicamera.data.model.AppUser
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.util.Locale

/*
 * Alert recipients, edited on the app's Alerts screen with the same picker as
 * the server's web Alerts page. Each alert stores `email_recipients` and
 * `push_recipients`; a picked user is stored as `user:<id>` and the server
 * resolves it to that user's current email address or ntfy topic when it
 * sends. Entries that reach nobody (an address that is not a user's, an
 * inactive or deleted user) are kept and shown so they can be unticked, never
 * dropped.
 *
 * The alerts live inside the server's whole camera config (`GET/PUT
 * /api/cameras`) and face rules. The app edits that JSON in place and changes
 * nothing but the recipient lists and AI Verify of the alerts it touches, so
 * settings the app doesn't model survive the round trip.
 */

enum class RecipientChannel { EMAIL, PUSH }

/**
 * Where an alert's recipients live: the cameras config, the face rules, or
 * the camera offline settings (`GET/PUT /api/settings/camera-offline`, which
 * keep email recipients under `recipients`).
 */
enum class AlertSource { CAMERAS, FACE_RULES, CAMERA_OFFLINE }

/**
 * One alert whose recipients can be picked. [path] leads from the root array
 * of [source] to the JSON object holding `email_recipients` / `push_recipients`.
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
    /** Null for alerts the vision model has nothing to check in. */
    val verify: AiVerify? = null,
)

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
    val zoneNamesByCamera = mutableMapOf<Pair<String, String>, String>()
    fun add(
        source: AlertSource,
        path: List<Any>,
        holder: JsonObject,
        title: String,
        scope: String,
        emailOn: Boolean,
        pushOn: Boolean,
        verify: AiVerify? = null,
    ) {
        targets += AlertTarget(
            key = source.name + path.joinToString("/", prefix = ":"),
            source = source, path = path, title = title, scope = scope,
            emailOn = emailOn, pushOn = pushOn,
            email = recipientList(holder["email_recipients"]),
            push = recipientList(holder["push_recipients"]),
            verify = verify,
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
            zone.str("id")?.let { zoneId ->
                zoneNames[zoneId] = zoneName
                cameraId?.let { zoneNamesByCamera[it to zoneId] = zoneName }
            }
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
                        schedule, title, scope, schedule.flag("email_enabled"), schedule.flag("push_enabled"), verify,
                    )
                }
            }
            for ((key, name) in BEHAVIOUR_ALERTS) {
                val rule = zone[key].obj() ?: continue
                add(
                    AlertSource.CAMERAS, listOf(ci, "detection", "zones", zi, key),
                    rule, rule.str("name")?.takeIf { key in NAMED_BEHAVIOUR_ALERTS } ?: name, scope,
                    rule.flag("email_enabled"), rule.flag("push_enabled"),
                )
            }
        }
        detection["sound"].obj()?.get("rules").arr()?.forEachIndexed sounds@{ ri, ruleElement ->
            val rule = ruleElement.obj() ?: return@sounds
            add(
                AlertSource.CAMERAS, listOf(ci, "detection", "sound", "rules", ri),
                rule, "Sound · " + (rule.str("name") ?: titleCase(rule.str("class") ?: "sound")), cameraName,
                rule.flag("email_enabled"), rule.flag("push_enabled"),
            )
        }
    }
    faceRules.forEachIndexed { fi, ruleElement ->
        val rule = ruleElement.obj() ?: return@forEachIndexed
        val camera = rule.str("camera_id")?.let { cameraNames[it] ?: it } ?: "All cameras"
        val zoneId = rule.str("zone_id")
        val zone = zoneId?.let { zid ->
            rule.str("camera_id")?.let { zoneNamesByCamera[it to zid] } ?: zoneNames[zid] ?: zid
        }
        add(
            AlertSource.FACE_RULES, listOf(fi),
            rule, "Person · " + (rule.str("name") ?: "Unknown"), listOfNotNull(camera, zone).joinToString(" · "),
            rule.flag("email_enabled"), rule.flag("push_enabled"),
        )
    }
    return targets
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
 * The camera offline [settings] with new recipient lists. The server rebuilds
 * these settings from the whole body it is sent, so everything else (the
 * on/off switch, the delay) goes back exactly as read.
 */
internal fun withOfflineRecipients(settings: JsonObject, email: List<String>, push: List<String>): JsonObject =
    JsonObject(
        settings + mapOf(
            "recipients" to JsonArray(email.map { JsonPrimitive(it) }),
            "push_recipients" to JsonArray(push.map { JsonPrimitive(it) }),
        ),
    )

/**
 * [root] with the object at [path] given new recipient lists. Face rules
 * store email recipients as a comma-separated string, as the server expects.
 */
internal fun withRecipients(
    root: JsonArray,
    path: List<Any>,
    source: AlertSource,
    email: List<String>,
    push: List<String>,
): JsonArray {
    val emailValue: JsonElement = if (source == AlertSource.FACE_RULES) {
        JsonPrimitive(email.joinToString(", "))
    } else {
        JsonArray(email.map { JsonPrimitive(it) })
    }
    return withValues(root, path, mapOf("email_recipients" to emailValue, "push_recipients" to JsonArray(push.map { JsonPrimitive(it) })))
}

/** The [cameras] config with AI Verify as [verify] has it. */
internal fun withAiVerify(cameras: JsonArray, verify: AiVerify): JsonArray =
    withValues(cameras, verify.path, mapOf("ai_verify" to JsonPrimitive(verify.on), "ai_verify_skip_above" to JsonPrimitive(verify.skipAbove)))

/** [root] with [values] set on the object at [path]. */
private fun withValues(root: JsonArray, path: List<Any>, values: Map<String, JsonElement>): JsonArray {
    fun update(element: JsonElement, rest: List<Any>): JsonElement {
        if (rest.isEmpty()) return JsonObject((element as JsonObject) + values)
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
)
