package com.daygle.aicamera.ui.zones

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.daygle.aicamera.data.FACE
import com.daygle.aicamera.data.MOTION
import com.daygle.aicamera.data.ZoneRule
import com.daygle.aicamera.ui.components.SettingsCard
import com.daygle.aicamera.ui.components.SettingsDivider
import com.daygle.aicamera.ui.components.SettingsRow
import com.daygle.aicamera.ui.components.SettingsSection
import com.daygle.aicamera.ui.components.SettingsSwitchRow
import com.daygle.aicamera.ui.formatEventLabel
import com.daygle.aicamera.ui.settings.FieldKind
import com.daygle.aicamera.ui.settings.SelectionDialog
import com.daygle.aicamera.ui.settings.SettingField
import com.daygle.aicamera.ui.settings.TimeDialog
import com.daygle.aicamera.ui.settings.ValueDialog
import com.daygle.aicamera.ui.settings.clock
import com.daygle.aicamera.ui.settings.counted
import com.daygle.aicamera.ui.settings.plainNumber
import java.math.BigDecimal
import java.math.MathContext

/** The server's names for how much movement counts. */
private val TRIGGERS = listOf(0.005 to "Very Sensitive", 0.01 to "Sensitive", 0.02 to "Normal", 0.04 to "Relaxed")

/** Used when a rule is first given times. */
private val FIRST_WINDOW = "18:00" to "06:00"

private val OBJECT_CONFIDENCE = SettingField(
    "min_confidence", "Minimum Confidence", FieldKind.DECIMAL, 0.01, 1.0,
    help = "Allowed: 0.01 to 1. Less certain detections are ignored in this zone.",
)
private val FACE_CONFIDENCE = SettingField(
    "min_confidence", "Minimum Confidence", FieldKind.DECIMAL, 0.0, 1.0,
    help = "Allowed: 0 to 1. Less certain faces are ignored in this zone.",
)
private val TRIGGER = SettingField(
    "trigger_fraction", "Trigger At", FieldKind.DECIMAL, 0.05, 50.0, unit = "%",
    help = "Allowed: 0.05 to 50. How much of the zone must change for motion to count.",
)

/** Limits on an object's box, the first two entered as a percentage of the picture. */
private val LIMITS = listOf(
    SettingField("min_box_area", "Smallest Size", FieldKind.DECIMAL, 0.01, 100.0, unit = "%", help = "Allowed: 0.01 to 100% of the picture. Smaller ones are ignored."),
    SettingField("max_box_area", "Largest Size", FieldKind.DECIMAL, 0.01, 100.0, unit = "%", help = "Allowed: 0.01 to 100% of the picture. Bigger ones are ignored."),
    SettingField("min_aspect_ratio", "Narrowest Shape", FieldKind.DECIMAL, 0.05, 20.0, help = "Allowed: 0.05 to 20. Width divided by height: a standing person is about 0.3 to 0.6, a car side-on 1.5 to 3."),
    SettingField("max_aspect_ratio", "Widest Shape", FieldKind.DECIMAL, 0.05, 20.0, help = "Allowed: 0.05 to 20. Width divided by height: a standing person is about 0.3 to 0.6, a car side-on 1.5 to 3."),
)

/** Exact: 0.07 is 7, not 7.000000000000001. */
internal fun toPercent(fraction: Double): String = plainNumber((BigDecimal(fraction.toString()) * BigDecimal(100)).toString())

/** As precise as the server stores it. */
internal fun fromPercent(percent: String): Double = BigDecimal(percent).divide(BigDecimal(100)).round(MathContext(6)).toDouble()

internal fun triggerName(trigger: Double): String =
    "${TRIGGERS.firstOrNull { it.first == trigger }?.second ?: "Custom"} (${toPercent(trigger)}% of the zone)"

/** What [rule] does, for the list of what a zone detects. */
internal fun ruleNote(rule: ZoneRule): String {
    if (!rule.enabled) return "Off"
    return listOfNotNull(
        if (rule.label == MOTION) triggerName(rule.motionTrigger) else "Confidence from ${plainNumber(rule.minConfidence.toString())}",
        if (rule.records) "Records" else "Doesn't record",
        "Alerts".takeIf { rule.alerts },
        "Set times".takeIf { rule.window != null },
        counted(rule.limits, "size limit").takeIf { rule.limits > 0 },
    ).joinToString(" · ")
}

/** One thing a zone detects: whether it is on, how sure or big it must be, and when. */
@Composable
internal fun RulePage(rule: ZoneRule, enabled: Boolean, onEdit: ((ZonesEditor) -> ZonesEditor) -> Unit) {
    val change: ((ZoneRule) -> ZoneRule) -> Unit = { edit -> onEdit { it.withOpenRule(edit) } }
    val name = formatEventLabel(rule.label)
    SettingsSection(title = "Detection", icon = Icons.Filled.CenterFocusStrong) {
        SettingsSwitchRow(
            title = "Detect",
            subtitle = if (rule.label == FACE) "While any zone of this camera detects faces, those outside such zones are ignored." else null,
            checked = rule.enabled,
            enabled = enabled,
            onCheckedChange = { on -> change { it.withFlag("enabled", on) } },
        )
        SettingsDivider()
        SettingsSwitchRow(
            title = "Record",
            subtitle = "Save a clip when this is detected here.",
            checked = rule.records,
            enabled = enabled,
            onCheckedChange = { on -> change { it.withFlag("record_on_detect", on) } },
        )
        SettingsDivider()
        if (rule.label == MOTION) {
            MotionRows(rule, enabled, change)
        } else {
            NumberRow(
                field = if (rule.label == FACE) FACE_CONFIDENCE else OBJECT_CONFIDENCE,
                current = plainNumber(rule.minConfidence.toString()),
                value = plainNumber(rule.minConfidence.toString()) +
                    if (rule.maxConfidence < 1) ", up to ${plainNumber(rule.maxConfidence.toString())}" else "",
                enabled = enabled,
                onSet = { text -> change { it.withNumber("min_confidence", text.toDouble()) } },
            )
        }
    }
    WindowSection(rule, enabled, change)
    if (rule.isObject) {
        SettingsSection(title = "Size and Shape", icon = Icons.Filled.Straighten) {
            LIMITS.forEachIndexed { index, field ->
                if (index > 0) SettingsDivider()
                val percent = field.unit != null
                val stored = rule.number(field.key)
                val shown = stored?.let { if (percent) toPercent(it) else plainNumber(it.toString()) }
                NumberRow(
                    field = field,
                    current = shown.orEmpty(),
                    value = shown?.let { if (percent) "$it% of the picture" else it } ?: "No Limit",
                    enabled = enabled,
                    onSet = { text -> change { it.withNumber(field.key, if (percent) fromPercent(text) else text.toDouble()) } },
                    onClear = { change { it.withNumber(field.key, null) } },
                )
            }
        }
    }
    Note(
        if (rule.alerts) {
            "This is emailed or pushed. Choose who gets it under Settings > Alerts, and turn delivery on or off on the web Alerts page."
        } else {
            "No email or push is sent for this. Turn that on in the web Alerts page."
        },
    )
    if (rule.isObject) {
        var confirm by remember { mutableStateOf(false) }
        if (confirm) {
            ConfirmDialog(
                title = "Remove $name?",
                text = "This zone stops detecting it" + (if (rule.alerts) ", and its alerts are deleted" else "") + ", once you save.",
                action = "Remove",
                onConfirm = { onEdit { it.withoutOpenRule() } },
                onDismiss = { confirm = false },
            )
        }
        SettingsCard {
            SettingsRow(title = "Remove from Zone", destructive = true, enabled = enabled, action = {}, onClick = { confirm = true })
        }
    }
}

@Composable
private fun MotionRows(rule: ZoneRule, enabled: Boolean, change: ((ZoneRule) -> ZoneRule) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    var entering by remember { mutableStateOf(false) }
    var lasting by remember { mutableStateOf(false) }
    val preset = TRIGGERS.firstOrNull { it.first == rule.motionTrigger }?.first
    if (choosing) {
        SelectionDialog(
            title = TRIGGER.label,
            options = TRIGGERS.map { it.first to triggerName(it.first) } + (null to "Custom…"),
            selectedKey = preset,
            onSelect = { trigger -> if (trigger == null) entering = true else change { it.withNumber("trigger_fraction", trigger) } },
            onDismiss = { choosing = false },
        )
    }
    if (entering) {
        ValueDialog(
            field = TRIGGER,
            current = toPercent(rule.motionTrigger),
            onSet = { text -> change { it.withNumber("trigger_fraction", fromPercent(text)) } },
            onDismiss = { entering = false },
        )
    }
    if (lasting) {
        SelectionDialog(
            title = "Must Last",
            options = (1..5).map { it to counted(it, "check") },
            selectedKey = rule.motionChecks,
            onSelect = { checks -> change { it.withMotionChecks(checks) } },
            onDismiss = { lasting = false },
        )
    }
    SettingsRow(
        title = TRIGGER.label,
        subtitle = "How much of the zone must change. Less is more sensitive.",
        value = triggerName(rule.motionTrigger),
        enabled = enabled,
        onClick = { choosing = true },
    )
    SettingsDivider()
    SettingsRow(
        title = "Must Last",
        subtitle = "Motion checks in a row that must see it. More ignores brief flickers.",
        value = counted(rule.motionChecks, "check"),
        enabled = enabled,
        onClick = { lasting = true },
    )
}

@Composable
private fun WindowSection(rule: ZoneRule, enabled: Boolean, change: ((ZoneRule) -> ZoneRule) -> Unit) {
    val window = rule.window
    var editing by remember { mutableStateOf<Boolean?>(null) }
    if (window != null) {
        editing?.let { start ->
            TimeDialog(
                title = if (start) "From" else "Until",
                current = if (start) window.first else window.second,
                onSet = { time -> change { if (start) it.withWindow(time, window.second) else it.withWindow(window.first, time) } },
                onDismiss = { editing = null },
            )
        }
    }
    SettingsSection(title = "When", icon = Icons.Filled.Schedule) {
        SettingsSwitchRow(
            title = "Only at Set Times",
            subtitle = if (window == null) "Recorded and alerted on at any time." else "Recorded and alerted on between these times.",
            checked = window != null,
            enabled = enabled,
            onCheckedChange = { on ->
                change { if (on) it.withWindow(FIRST_WINDOW.first, FIRST_WINDOW.second) else it.withWindow(null, null) }
            },
        )
        if (window != null) {
            SettingsDivider()
            SettingsRow(title = "From", value = clock(window.first), enabled = enabled, onClick = { editing = true })
            SettingsDivider()
            SettingsRow(title = "Until", value = clock(window.second), enabled = enabled, onClick = { editing = false })
        }
    }
}

/** A number to enter. [onClear], if any, takes the limit away. */
@Composable
private fun NumberRow(
    field: SettingField,
    current: String,
    value: String,
    enabled: Boolean,
    onSet: (String) -> Unit,
    onClear: (() -> Unit)? = null,
) {
    var editing by remember { mutableStateOf(false) }
    if (editing) {
        ValueDialog(
            field = field,
            current = current,
            onSet = onSet,
            onDismiss = { editing = false },
            onUseDefault = onClear,
            defaultLabel = "No Limit",
        )
    }
    SettingsRow(title = field.label, value = value, enabled = enabled, onClick = { editing = true })
}
