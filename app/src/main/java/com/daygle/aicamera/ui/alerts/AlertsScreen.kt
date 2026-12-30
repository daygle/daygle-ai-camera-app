package com.daygle.aicamera.ui.alerts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.daygle.aicamera.data.AiVerify
import com.daygle.aicamera.data.AlertConfig
import com.daygle.aicamera.data.AlertPlace
import com.daygle.aicamera.data.AlertSource
import com.daygle.aicamera.data.AlertTarget
import com.daygle.aicamera.data.RecipientChannel
import com.daygle.aicamera.data.hasPersonAlert
import com.daygle.aicamera.data.model.AppUser
import com.daygle.aicamera.data.model.EnrolledPerson
import com.daygle.aicamera.ui.components.RecipientPicker
import com.daygle.aicamera.ui.components.SettingsDivider
import com.daygle.aicamera.ui.components.SettingsRow
import com.daygle.aicamera.ui.components.SettingsSection
import com.daygle.aicamera.ui.components.SettingsSwitchRow
import com.daygle.aicamera.ui.settings.FieldKind
import com.daygle.aicamera.ui.settings.SelectionDialog
import com.daygle.aicamera.ui.settings.SettingField
import com.daygle.aicamera.ui.settings.ValueDialog
import com.daygle.aicamera.ui.settings.WindowRows
import com.daygle.aicamera.ui.settings.clock
import com.daygle.aicamera.ui.settings.plainNumber
import com.daygle.aicamera.ui.zones.ConfirmDialog
import kotlinx.serialization.json.JsonPrimitive

/**
 * Admins only: turn each alert's emails and pushes on or off, pick who gets
 * them with the same user picker as the server's web Alerts page, and set
 * when they are sent, on how many schedules, how soon they can go off again
 * and which ones the vision model checks first. Alerts for recognized and
 * unknown people are added and removed here too.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlertsScreen(onBack: () -> Unit, viewModel: AlertsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    // A new alert goes last, after the warnings and the others.
    var shown by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(state.added) {
        if (state.added > shown) list.animateScrollToItem(state.targets.size)
        shown = state.added
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Alerts", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
        bottomBar = {
            if (state.config != null) {
                // Opaque, so the list doesn't show through behind the button
                // as it scrolls under the bar.
                Surface(color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 3.dp) {
                    Column(
                        Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                        Button(
                            onClick = viewModel::save,
                            enabled = state.dirty && !state.saving,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (state.saving) "Saving…" else "Save Changes")
                        }
                    }
                }
            }
        },
    ) { padding ->
        when {
            state.loading -> Centered(padding) { CircularProgressIndicator() }
            state.notAdmin -> Notice(padding, "Only administrators can change alerts.")
            state.error != null -> Notice(padding, state.error.orEmpty(), retry = viewModel::load)
            state.targets.isEmpty() && state.places.isEmpty() -> Notice(padding, "No alerts are set up yet. Choose what to detect in Settings > Camera Zones, or on the server's Sounds and Alerts pages.")
            else -> LazyColumn(
                state = list,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // Always there, so a warning that comes in after the list isn't added above what is on screen.
                item(key = "warning") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        (state.deliveryWarnings + listOfNotNull(state.verifyWarning, state.recognitionWarning)).forEach {
                            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
                items(state.targets, key = { it.key }) { target ->
                    AlertCard(
                        target = target,
                        users = state.config?.users.orEmpty(),
                        // A save sends the switches as they were when it began.
                        enabled = !state.saving,
                        onVerify = viewModel::onVerify,
                        onChannel = { channel, on -> viewModel.onChannel(target.key, channel, on) },
                        onWindow = { times -> viewModel.onWindow(target.key, times) },
                        onListening = { times -> viewModel.onListening(target.key, times) },
                        onCooldown = { seconds -> viewModel.onCooldown(target.key, seconds) },
                        onAddSchedule = { viewModel.onAddSchedule(target.key) },
                        onRemoveSchedule = { viewModel.onRemoveSchedule(target.key) },
                        onRemovePerson = { viewModel.onRemovePerson(target.key) },
                        onRecipient = { channel, value, checked -> viewModel.onRecipient(target.key, channel, value, checked) },
                    )
                }
                if (state.places.isNotEmpty()) {
                    item(key = "people") {
                        AddPersonCard(state.places, state.config, enabled = !state.saving, onAdd = viewModel::onAddPerson)
                    }
                }
            }
        }
    }
}

@Composable
private fun Centered(padding: PaddingValues, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) { content() }
}

@Composable
private fun Notice(padding: PaddingValues, text: String, retry: (() -> Unit)? = null) {
    Centered(padding) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (retry != null) {
            OutlinedButton(onClick = retry, modifier = Modifier.padding(top = 12.dp)) { Text("Try Again") }
        }
    }
}

@Composable
private fun AlertCard(
    target: AlertTarget,
    users: List<AppUser>,
    enabled: Boolean,
    onVerify: (AiVerify) -> Unit,
    onChannel: (RecipientChannel, Boolean) -> Unit,
    onWindow: (Pair<String, String>?) -> Unit,
    onListening: (Pair<String, String>?) -> Unit,
    onCooldown: (Double) -> Unit,
    onAddSchedule: () -> Unit,
    onRemoveSchedule: () -> Unit,
    onRemovePerson: () -> Unit,
    onRecipient: (RecipientChannel, String, Boolean) -> Unit,
) {
    // One switch for both channels, and with nobody ticked its emails go to the From address.
    val offline = target.source == AlertSource.CAMERA_OFFLINE
    SettingsSection(title = target.title) {
        // Inset to line up with the section title above.
        Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(target.scope, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (target.inactive) {
                Text(
                    "Detection is turned off here, so no alerts are sent.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            } else if (target.facesOff) {
                Text(
                    "This zone doesn't detect faces, so this alert may never be sent. Turn on Faces for it in Settings > Camera Zones.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        if (offline) {
            SettingsSwitchRow(
                title = "Send Alerts",
                subtitle = "By email and push, for every camera.",
                checked = target.emailOn,
                enabled = enabled,
                onCheckedChange = { onChannel(RecipientChannel.EMAIL, it) },
            )
        }
        ChannelSection(target, RecipientChannel.EMAIL, users, enabled, onChannel, onRecipient)
        if (!offline) SettingsDivider()
        ChannelSection(target, RecipientChannel.PUSH, users, enabled, onChannel, onRecipient)
        if (target.timed && (target.emailOn || target.pushOn)) {
            SettingsDivider()
            WindowRows(if (target.isSound) "Only Send at Set Times" else "Only at Set Times", windowNote(target), target.window, enabled, onWindow)
        }
        // These two also without email or push, as they hold back what is recorded too.
        if (target.isSound) {
            SettingsDivider()
            WindowRows("Only Listen at Set Times", listeningNote(target), target.detected, enabled, onListening)
        }
        target.cooldown?.let { cooldown ->
            SettingsDivider()
            CooldownRow(target, cooldown, enabled, onCooldown)
        }
        target.verify?.let { verify ->
            SettingsDivider()
            SettingsSwitchRow(
                title = "AI Verify",
                subtitle = verifyNote(verify),
                checked = verify.on,
                enabled = enabled,
                onCheckedChange = { onVerify(verify.copy(on = it)) },
            )
            if (verify.on) {
                SettingsDivider()
                SkipAboveRow(verify, enabled, onVerify)
            }
        }
        if (target.source == AlertSource.FACE_RULES) {
            SettingsDivider()
            RemoveRow(
                "Remove Alert", "Remove This Alert?", "${target.title} for ${target.scope} is no longer sent, once you save.",
                target, enabled, onRemovePerson,
            )
        }
        if (target.schedules > 1) {
            SettingsDivider()
            RemoveRow(
                "Remove Schedule", "Remove This Schedule?", "${target.title} for ${target.scope} is no longer sent, once you save. Other schedules stay.",
                target, enabled, onRemoveSchedule,
            )
        }
        if (target.lastSchedule) {
            SettingsDivider()
            SettingsRow(
                title = "Add Schedule",
                subtitle = "To send this alert to other people or at other times as well.",
                enabled = enabled,
                onClick = onAddSchedule,
            )
        }
    }
}

/** Pick a zone, then who in it to be told about. */
@Composable
private fun AddPersonCard(places: List<AlertPlace>, config: AlertConfig?, enabled: Boolean, onAdd: (AlertPlace, EnrolledPerson?) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    var place by remember { mutableStateOf<AlertPlace?>(null) }
    if (choosing) {
        val notes = places.filter { it.off || !it.faces }.associateWith { if (it.off) "Turned off" else "Doesn't detect faces" }
        SelectionDialog(
            title = "Which Zone?",
            options = places.map { it to "${it.camera} · ${it.zone}" },
            selectedKey = null,
            onSelect = { place = it },
            onDismiss = { choosing = false },
            notes = notes,
        )
    }
    place?.let { chosen ->
        val people = config?.people.orEmpty()
        // Unknown people have no id, and ids start at 1.
        val options = listOf(0 to "Unknown Person") + people.map { it.id to it.name }
        SelectionDialog(
            title = "Who?",
            options = options,
            selectedKey = null,
            onSelect = { id -> onAdd(chosen, people.firstOrNull { it.id == id }) },
            onDismiss = { place = null },
            unavailable = options.map { it.first }
                .filter { id -> config != null && hasPersonAlert(config.faceRules, chosen, people.firstOrNull { it.id == id }) }
                .associateWith { "Already has an alert here" },
            notes = mapOf(0 to "Anyone the server doesn't recognize") + people.filter { it.faceCount == 0 }.associate { it.id to "No photos of their face yet" },
        )
    }
    SettingsSection(title = "People") {
        SettingsRow(
            title = "Add Alert for a Person",
            subtitle = "For someone the server recognizes, or anyone it doesn't. People are enrolled on the server's Face Recognition page.",
            enabled = enabled,
            onClick = { if (places.size == 1) place = places.single() else choosing = true },
        )
    }
}

/** Asks first, unless nothing has been set on [target] yet. */
@Composable
private fun RemoveRow(title: String, question: String, text: String, target: AlertTarget, enabled: Boolean, onRemove: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    if (confirm) {
        ConfirmDialog(
            title = question,
            text = text,
            action = "Remove",
            onConfirm = onRemove,
            onDismiss = { confirm = false },
        )
    }
    SettingsRow(
        title = title,
        destructive = true,
        enabled = enabled,
        onClick = { if (target.blank) onRemove() else confirm = true },
    )
}

/** The switch for one channel and, while it is on, who gets it. */
@Composable
private fun ChannelSection(
    target: AlertTarget,
    channel: RecipientChannel,
    users: List<AppUser>,
    enabled: Boolean,
    onChannel: (RecipientChannel, Boolean) -> Unit,
    onRecipient: (RecipientChannel, String, Boolean) -> Unit,
) {
    val email = channel == RecipientChannel.EMAIL
    val on = target.isOn(channel)
    val offline = target.source == AlertSource.CAMERA_OFFLINE
    if (!offline) {
        SettingsSwitchRow(
            title = if (email) "Email" else "Push",
            checked = on,
            enabled = enabled,
            onCheckedChange = { onChannel(channel, it) },
        )
    }
    if (!on) return
    Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp)) {
        RecipientPicker(
            legend = if (email) "Email Recipients" else "Push Recipients",
            emptyNote = if (email) {
                "No users have an email address yet. Add one on the server's Users page."
            } else {
                "No users have a push topic yet. Each user sets one as Push Topic on their profile."
            },
            selected = target.recipients(channel),
            users = users,
            channel = channel,
            onToggle = onRecipient,
            footer = when {
                !email -> "With nobody ticked, pushes go to the shared topic."
                offline -> "With nobody ticked, offline emails go to the From address set under Email Delivery."
                else -> null
            },
            enabled = enabled,
        )
        if (target.reachesNobody(channel, users)) {
            Text(
                if (email) "Nobody gets this email yet. Tick who should." else "Nobody ticked can get this push.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun windowNote(target: AlertTarget): String = listOfNotNull(
    if (target.window == null) {
        "Sent whenever it goes off."
    } else {
        "Sent only between these times, in the time zone of the administrator's web profile."
    },
    // A sound shows these times itself.
    target.detected?.takeIf { !target.isSound }?.let { (start, end) -> "It is only detected from ${clock(start)} to ${clock(end)}." },
).joinToString(" ")

private fun listeningNote(target: AlertTarget): String =
    if (target.detected == null) {
        "Listened for all day."
    } else {
        "Outside these times it sets off no recording or alert. They are in the time zone of the administrator's web profile."
    }

/** How long before an alert can go off again. */
@Composable
private fun CooldownRow(target: AlertTarget, cooldown: Double, enabled: Boolean, onSet: (Double) -> Unit) {
    val field = cooldownField(target)
    val value = plainNumber(cooldown.toString())
    var editing by remember { mutableStateOf(false) }
    if (editing) {
        ValueDialog(field = field, current = value, onSet = { onSet(it.toDouble()) }, onDismiss = { editing = false })
    }
    SettingsRow(
        title = field.label,
        subtitle = if (target.perObject) "How long before the same object can set it off again." else "How long before it can go off again.",
        value = field.summary(JsonPrimitive(value)),
        enabled = enabled,
        onClick = { editing = true },
    )
}

/** Line crossings count the time for each object by itself. */
private val AlertTarget.perObject: Boolean get() = path.lastOrNull() == "tripwire"

/** The server raises a sound's cooldown to 5 seconds and keeps fractions of one, and stores no more than a day for AI tags. */
internal fun cooldownField(target: AlertTarget): SettingField {
    val sound = target.isSound
    return SettingField(
        "cooldown_seconds", "Cooldown", if (sound) FieldKind.DECIMAL else FieldKind.INTEGER, if (sound) 5.0 else 0.0, 86400.0,
        unit = "seconds", zero = if (sound) null else "None",
    )
}

private val SKIP_ABOVE = SettingField(
    "ai_verify_skip_above", "AI Verify Skip Above", FieldKind.DECIMAL, 0.0, 1.0,
    help = "Allowed: 0 to 1. Alerts at or above this confidence are sent without asking the model. 1 checks every alert.",
)

/** From which confidence alerts are sent without asking the model. */
@Composable
private fun SkipAboveRow(verify: AiVerify, enabled: Boolean, onVerify: (AiVerify) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    if (editing) {
        ValueDialog(
            field = SKIP_ABOVE,
            current = plainNumber(verify.skipAbove.toString()),
            onSet = { text -> onVerify(verify.copy(skipAbove = text.toDouble())) },
            onDismiss = { editing = false },
        )
    }
    SettingsRow(
        title = SKIP_ABOVE.label,
        subtitle = "Alerts at or above this confidence are sent without asking the model.",
        value = skipAboveValue(verify.skipAbove),
        enabled = enabled,
        onClick = { editing = true },
    )
}

internal fun skipAboveValue(skipAbove: Double): String = when (skipAbove) {
    0.0 -> "0 · Checks No Alerts"
    1.0 -> "1 · Checks Every Alert"
    else -> plainNumber(skipAbove.toString())
}

internal fun verifyNote(verify: AiVerify): String = listOfNotNull(
    "The vision model confirms it's really there before the alert is sent.",
    if (verify.schedules > 1) "Applies to every schedule of this alert." else null,
).joinToString(" ")
