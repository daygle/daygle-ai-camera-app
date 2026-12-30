package com.daygle.aicamera.ui.sounds

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.toColorInt
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.daygle.aicamera.data.hexColor
import com.daygle.aicamera.data.model.SoundClass
import com.daygle.aicamera.ui.components.SettingsDivider
import com.daygle.aicamera.ui.components.SettingsRow
import com.daygle.aicamera.ui.components.SettingsSection
import com.daygle.aicamera.ui.settings.SettingsSubScaffold
import com.daygle.aicamera.ui.zones.Note

/** The server's colour for a sound that has none of its own. */
private const val DEFAULT_COLOR = "#a855f7"

/** Quick choices; any other colour can be entered. */
private val PALETTE = listOf(
    DEFAULT_COLOR to "Purple",
    "#ec4899" to "Pink",
    "#ef4444" to "Red",
    "#f97316" to "Orange",
    "#eab308" to "Yellow",
    "#22c55e" to "Green",
    "#14b8a6" to "Teal",
    "#06b6d4" to "Cyan",
    "#3b82f6" to "Blue",
    "#94a3b8" to "Grey",
)

/** How a sound's [color] reads on screen. */
internal fun colorName(color: String?): String = when (color) {
    null -> "Default"
    else -> PALETTE.firstOrNull { it.first == color }?.second ?: color
}

/** Admins only: the colour each sound has in lists, here and on the server's web pages, for all cameras. */
@Composable
fun SoundColorsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SoundColorsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var choosing by rememberSaveable { mutableStateOf<String?>(null) }
    state.classes.firstOrNull { it.id == choosing }?.let { sound ->
        ColorDialog(
            sound = sound,
            current = state.colors[sound.id],
            onSet = { viewModel.setColor(sound.id, it) },
            onDismiss = { choosing = null },
        )
    }
    SettingsSubScaffold(title = "Sound Colours", onBack = onBack, modifier = modifier) {
        if (state.loading) {
            CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).padding(top = 32.dp))
            return@SettingsSubScaffold
        }
        state.error?.let { error ->
            Text(
                error,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 32.dp),
            )
            OutlinedButton(onClick = viewModel::load, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("Try Again") }
            return@SettingsSubScaffold
        }
        Note("The colour of each sound in this app's lists and on the server's web pages. It applies to every camera and every user.")
        state.saveError?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 4.dp))
        }
        SettingsSection(title = "Colours", icon = Icons.Filled.Palette) {
            state.classes.forEachIndexed { index, sound ->
                if (index > 0) SettingsDivider()
                val color = state.colors[sound.id]
                SettingsRow(
                    title = sound.displayName,
                    subtitle = if (state.saving == sound.id) "Saving…" else colorName(color),
                    enabled = state.saving == null,
                    action = { Swatch(color ?: DEFAULT_COLOR, 24.dp) },
                    onClick = { choosing = sound.id },
                )
            }
        }
    }
}

@Composable
private fun Swatch(color: String, size: Dp, modifier: Modifier = Modifier, content: @Composable () -> Unit = {}) {
    Box(
        modifier
            .size(size)
            .background(Color(color.toColorInt()), CircleShape)
            .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
        contentAlignment = Alignment.Center,
    ) { content() }
}

@Composable
private fun ColorDialog(sound: SoundClass, current: String?, onSet: (String?) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(current ?: DEFAULT_COLOR) }
    val color = hexColor(text)
    val save = {
        if (color != null) {
            onSet(color)
            onDismiss()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(sound.displayName) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    maxItemsInEachRow = 5,
                ) {
                    PALETTE.forEach { (choice, name) ->
                        val chosen = choice == color
                        // Big enough to tap, with the circle inside it.
                        Box(
                            Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .selectable(selected = chosen, role = Role.RadioButton) { text = choice }
                                .semantics { contentDescription = name },
                            contentAlignment = Alignment.Center,
                        ) {
                            Swatch(choice, 36.dp) { if (chosen) ChosenMark(choice) }
                        }
                    }
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Colour Code") },
                    leadingIcon = { if (color != null) Swatch(color, 24.dp) },
                    supportingText = { Text("Six digits from 0 to 9 and a to f, such as #ff5a5f.") },
                    isError = color == null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = save, enabled = color != null) { Text("Save") } },
        dismissButton = {
            if (current != null) {
                TextButton(onClick = {
                    onSet(null)
                    onDismiss()
                }) { Text("Use Default") }
            }
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
private fun ChosenMark(color: String) {
    val dark = remember(color) { Color(color.toColorInt()).luminance() < 0.4f }
    Icon(Icons.Filled.Check, contentDescription = null, tint = if (dark) Color.White else Color.Black, modifier = Modifier.size(20.dp))
}
