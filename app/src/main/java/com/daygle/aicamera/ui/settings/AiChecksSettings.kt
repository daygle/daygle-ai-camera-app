package com.daygle.aicamera.ui.settings

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.daygle.aicamera.data.ServerSettingsGroup
import com.daygle.aicamera.data.model.AiCheckStats
import com.daygle.aicamera.data.model.AiModel
import com.daygle.aicamera.data.model.AiTestResult
import com.daygle.aicamera.data.model.Camera
import com.daygle.aicamera.data.model.DescribePastStatus
import com.daygle.aicamera.data.model.FalsePositiveStats
import com.daygle.aicamera.data.model.OllamaStatus
import com.daygle.aicamera.ui.LocalUse24Hour
import com.daygle.aicamera.ui.PollWhile
import com.daygle.aicamera.ui.components.SettingsDivider
import com.daygle.aicamera.ui.components.SettingsRow
import com.daygle.aicamera.ui.components.SettingsSection
import com.daygle.aicamera.ui.formatTimestamp
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale

internal fun counted(count: Int, noun: String): String = "$count $noun${if (count == 1) "" else "s"}"

private fun seconds(ms: Double): String = String.format(Locale.US, "%.1f s", ms / 1000)

/** Whether the vision model answers, what it made of recent alerts, and a way to try it. */
@Composable
internal fun AiChecksStatusSection(state: ServerSettingsUiState, checks: AiChecksViewModel, ai: AiChecksUiState) {
    // Again after a save, which may have changed the model.
    LaunchedEffect(state.baseline(ServerSettingsGroup.AI_CHECKS)) { checks.loadModel() }
    SettingsSection(title = "Status", icon = Icons.Filled.Info) {
        val stats = ai.stats
        val use24Hour = LocalUse24Hour.current
        SettingsRow(
            title = "Vision Model",
            subtitle = if (stats == null) ai.statsError else modelNote(stats) { formatTimestamp(it, use24Hour) },
            value = when (stats?.health?.state) {
                null -> if (ai.statsError == null) "Checking…" else "Unknown"
                "ok" -> "Online"
                "error" -> "Failing"
                else -> "Not Asked Yet"
            },
        )
        SettingsDivider()
        if (stats != null) {
            SettingsRow(
                title = "Alerts, Last ${counted(stats.days, "Day")}",
                subtitle = "Choose which alerts it checks with AI Verify in Settings > Alerts.",
                value = "${stats.confirmed} confirmed · ${stats.filtered} filtered out · ${stats.unverified} sent unchecked",
            )
            SettingsDivider()
        }
        SettingsRow(
            title = if (ai.testing) "Asking the Model…" else "Test on Latest Event",
            subtitle = when {
                ai.testing -> "This can take a minute or more."
                state.dirty(ServerSettingsGroup.AI_CHECKS) -> "Uses your unsaved changes."
                else -> null
            },
            value = ai.test?.let(::describeTest) ?: ai.testError,
            enabled = !ai.testing && state.saving == null,
            onClick = { checks.test(state.payload(ServerSettingsGroup.AI_CHECKS)) },
        )
        val shown = remember(ai.test) { ai.test?.image?.let(::decodeImage) }
        if (shown != null) {
            Image(
                bitmap = shown,
                contentDescription = "What the model was shown",
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 16.dp).heightIn(max = 240.dp),
            )
        }
    }
}

/** When the model last answered or why it didn't, and how long it takes. */
internal fun modelNote(stats: AiCheckStats, time: (String) -> String): String {
    val health = stats.health
    val note = when (health.state) {
        "ok" -> health.lastSuccess?.let { "Last answered ${time(it)}" }
        "error" -> listOfNotNull(health.lastError ?: "The last request failed", health.lastErrorAt?.let(time)).joinToString(" · ")
        else -> "Nothing was asked since the server started."
    }
    return listOfNotNull(note, stats.averageMs?.let { "${seconds(it)} per check" }).joinToString(" · ")
}

/** What the model said, in a sentence or two. */
internal fun describeTest(result: AiTestResult): String {
    val took = result.latencyMs?.let { " in ${seconds(it)}" }.orEmpty()
    val verdicts = result.verification
    val answer = if (verdicts == null) {
        listOfNotNull("The model answered$took.", result.message).joinToString(" ")
    } else {
        val labels = verdicts.labels.entries.joinToString("; ") { (label, verdict) ->
            val said = when {
                verdict.error != null -> "error"
                verdict.unsure -> "unsure, so the alert would be sent"
                verdict.present == true -> "confirmed"
                else -> "not there"
            }
            val why = (verdict.error ?: verdict.reason)?.takeIf { it.isNotBlank() }
            "${label.replaceFirstChar { it.uppercase(Locale.ROOT) }}: $said" + why?.let { " ($it)" }.orEmpty()
        }
        "Event ${result.eventId}$took. ${labels.ifEmpty { verdicts.reason ?: verdicts.status.orEmpty() }.trimEnd('.', ' ')}."
    }
    return if (result.modelListed == false) "$answer The server doesn't list this model: check its name." else answer
}

private fun decodeImage(data: String): ImageBitmap? = runCatching {
    val bytes = Base64.decode(data.substringAfter("base64,"), Base64.DEFAULT)
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
}.getOrNull()

private val PAST_PERIODS = listOf(24 to "24 Hours", 72 to "3 Days", 168 to "7 Days", 720 to "30 Days")

/** Describes events from before descriptions were turned on. */
@Composable
internal fun DescribePastSection(state: ServerSettingsUiState, checks: AiChecksViewModel, ai: AiChecksUiState) {
    PollWhile(ai.past.running, poll = checks::refreshPast)
    var choosing by remember { mutableStateOf(false) }
    if (choosing) {
        SelectionDialog<Int?>(
            title = "Describe Events from the Last",
            options = PAST_PERIODS,
            selectedKey = null,
            onSelect = { hours -> hours?.let(checks::describePast) },
            onDismiss = { choosing = false },
        )
    }
    SettingsSection(title = "Past Events", icon = Icons.Filled.History) {
        val dirty = state.dirty(ServerSettingsGroup.AI_CHECKS)
        SettingsRow(
            title = "Describe Past Events",
            subtitle = if (dirty) "Save your changes first." else "Uses the settings above, and makes older footage searchable.",
            value = ai.pastError ?: pastNote(ai.past),
            enabled = !dirty && !ai.past.running && !ai.startingPast && state.saving == null,
            onClick = { choosing = true },
        )
    }
}

internal fun pastNote(past: DescribePastStatus): String? = when {
    past.running -> "Describing… ${past.done + past.failed} of ${past.total} done"
    past.finishedAt == null -> null
    past.total == 0 -> "Nothing to describe in that period."
    else -> "Finished: ${past.done} described" + if (past.failed > 0) ", ${past.failed} failed" else ""
}

/** How many false positives there are, and a way to delete the old ones now. */
@Composable
internal fun FalsePositiveStatusSection(state: ServerSettingsUiState, checks: AiChecksViewModel, ai: AiChecksUiState) {
    // Again after a save: the settings decide which can be purged.
    LaunchedEffect(state.baseline(ServerSettingsGroup.FALSE_POSITIVES)) { checks.loadFalsePositives() }
    var confirming by remember { mutableStateOf(false) }
    val stats = ai.falsePositives
    val ready = stats?.let(::purgeable)
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Delete false positives?") },
            text = { Text("This deletes ${ready ?: "every false positive old enough to purge"}. They can't be recovered.") },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    checks.purge()
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } },
        )
    }
    SettingsSection(title = "Status", icon = Icons.Filled.Info) {
        SettingsRow(
            title = "Marked, Last ${counted(stats?.days ?: 7, "Day")}",
            subtitle = ai.falsePositivesError,
            value = stats?.let { "${it.ai} by the AI · ${it.user} by people" } ?: if (ai.falsePositivesError == null) "Checking…" else "Unknown",
        )
        SettingsDivider()
        val dirty = state.dirty(ServerSettingsGroup.FALSE_POSITIVES)
        val nothing = stats?.purgeableRecordings == 0 && stats.purgeableEvents == 0
        SettingsRow(
            title = if (ai.purging) "Purging…" else "Purge Now",
            subtitle = when {
                dirty -> "Save your changes first."
                nothing -> "Nothing is old enough to purge."
                else -> ready?.let { "Ready to purge: $it" }
            },
            value = ai.purged,
            enabled = !dirty && !nothing && stats != null && !ai.purging && state.saving == null,
            onClick = { confirming = true },
        )
    }
}

internal fun purgeable(stats: FalsePositiveStats): String? {
    val recordings = stats.purgeableRecordings ?: return null
    return "${counted(recordings, "recording")} with ${if (recordings == 1) "its" else "their"} events, and ${counted(stats.purgeableEvents ?: 0, "other event")}"
}

/**
 * The models to choose from when the camera server's own model server is the
 * one in use. Those known not to read pictures are left out.
 */
internal fun visionModels(state: ServerSettingsUiState, ollama: OllamaStatus?): List<AiModel> {
    if (ollama == null || !usesOllama(state, ollama)) return emptyList()
    return ollama.models.filter { it.vision != false }
        .map { AiModel(label = "${it.name} · ${modelBytes(it.size)}", path = it.name, installed = true) }
}

/** Whether the vision model is asked for at the camera server's own model server. */
internal fun usesOllama(state: ServerSettingsUiState, ollama: OllamaStatus): Boolean {
    fun address(url: String) = url.trim().trimEnd('/').lowercase(Locale.ROOT).replace("//localhost", "//127.0.0.1")
    val url = (state.values(ServerSettingsGroup.AI_CHECKS)["server_url"] as? JsonPrimitive)?.content.orEmpty()
    return address(url) == address(ollama.url)
}

/** A list of cameras as a row; none chosen means all of them. */
@Composable
internal fun CameraListRow(field: SettingField, value: JsonElement?, cameras: List<Camera>?, enabled: Boolean, onChange: (JsonPrimitive) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    val chosen = field.entries(value)
    if (choosing && cameras != null) {
        CameraListDialog(field.label, chosen, cameras, { onChange(JsonPrimitive(it.joinToString(","))) }) { choosing = false }
    }
    SettingsRow(
        title = field.label,
        value = cameraNames(chosen, cameras.orEmpty()),
        enabled = enabled && cameras != null,
        onClick = { choosing = true },
    )
}

internal fun cameraNames(chosen: List<String>, cameras: List<Camera>): String =
    if (chosen.isEmpty()) "All Cameras" else chosen.joinToString(", ") { id -> cameras.firstOrNull { it.id == id }?.displayName ?: id }

@Composable
private fun CameraListDialog(title: String, chosen: List<String>, cameras: List<Camera>, onSet: (List<String>) -> Unit, onDismiss: () -> Unit) {
    var ticked by remember { mutableStateOf(chosen) }
    // A chosen camera that is gone can still be unticked.
    val all = cameras.map { it.id to it.displayName } + chosen.filter { id -> cameras.none { it.id == id } }.map { it to "$it (removed)" }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("With none ticked, all cameras are used.", style = MaterialTheme.typography.bodySmall)
                all.forEach { (id, name) ->
                    Row(
                        Modifier.fillMaxWidth().clickable { ticked = if (id in ticked) ticked - id else ticked + id }.padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = id in ticked, onCheckedChange = null)
                        Spacer(Modifier.width(12.dp))
                        Text(name, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSet(ticked)
                onDismiss()
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
