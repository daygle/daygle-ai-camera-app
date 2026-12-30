package com.daygle.aicamera.data

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.Locale

/*
 * The colour of each sound in lists, here and on the server's web pages. The
 * server keeps them with the colours of objects, in its Objects settings, and replaces all
 * of those with what it is sent.
 */

private const val COLORS = "box_colors"
private val HEX_COLOR = Regex("#[0-9a-f]{6}")

/** `label -> #rrggbb` for the labels that have a colour of their own. */
internal fun labelColors(objectSettings: JsonObject): Map<String, String> =
    (objectSettings[COLORS] as? JsonObject).orEmpty().mapNotNull { (label, color) ->
        (color as? JsonPrimitive)?.contentOrNull?.let(::hexColor)?.let { label to it }
    }.toMap()

/** The settings to send so that [label] has [color], or the default one for null. All else stays as it is. */
internal fun withLabelColor(objectSettings: JsonObject, label: String, color: String?): JsonObject {
    val others = (objectSettings[COLORS] as? JsonObject).orEmpty() - label
    val colors = if (color == null) others else others + (label to JsonPrimitive(color))
    // Not a setting: the labels of the server's model, which only come along when reading.
    return JsonObject(objectSettings - "available_labels" + (COLORS to JsonObject(colors)))
}

/** [text] as the server stores a colour, `#rrggbb`, or null when it is none. The `#` can be left out. */
internal fun hexColor(text: String): String? =
    "#${text.trim().removePrefix("#").lowercase(Locale.ROOT)}".takeIf(HEX_COLOR::matches)
