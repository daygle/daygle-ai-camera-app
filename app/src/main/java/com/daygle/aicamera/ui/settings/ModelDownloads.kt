package com.daygle.aicamera.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.daygle.aicamera.data.CloudflareAccessRequiredException
import com.daygle.aicamera.data.ServerSettingsGroup
import com.daygle.aicamera.data.model.AiModel
import com.daygle.aicamera.data.model.OllamaStatus
import com.daygle.aicamera.ui.PollWhile
import com.daygle.aicamera.ui.components.SettingsDivider
import com.daygle.aicamera.ui.components.SettingsRow
import com.daygle.aicamera.ui.components.SettingsSection
import kotlinx.serialization.json.JsonObject
import retrofit2.HttpException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.util.Locale
import javax.net.ssl.SSLHandshakeException

enum class DownloadStep {
    RUNNING,

    /** The connection dropped; the server may still be at it. */
    LOST,
    DONE,
    FAILED,
}

/** A detection model being installed on the server, or made again. */
data class ModelDownload(
    val model: AiModel,
    /** `640`, or `640x384` for a widescreen one. */
    val size: String,
    val step: DownloadStep = DownloadStep.RUNNING,
    /** Why it failed or, when it is done, why the detector could not take it on. */
    val error: String? = null,
    /** Whether [model] is an installed one being made again. */
    val updating: Boolean = false,
) {
    fun sameAs(other: ModelDownload) = model.id == other.model.id && size == other.size

    /** Whether [models], as they are now, show that it has finished. */
    fun landedIn(models: List<AiModel>): Boolean {
        val now = models.firstOrNull { it.installed && it.id == model.id && it.size?.content == size } ?: return false
        return !updating || now.installedVersion != model.installedVersion || now.sizeBytes != model.sizeBytes ||
            now.updateForCloseUps != model.updateForCloseUps
    }
}

/** The sizes the web dashboard offers. */
internal val MODEL_SIZES = listOf(
    "320" to "320×320 (Fast)", "416" to "416×416", "480" to "480×480", "512" to "512×512", "640" to "640×640 (Default)",
    "768" to "768×768", "800" to "800×800", "896" to "896×896", "1024" to "1024×1024 (Accurate)", "1280" to "1280×1280 (Slowest)",
    "640x384" to "640×384 Widescreen", "768x448" to "768×448 Widescreen", "832x480" to "832×480 Widescreen",
    "1024x576" to "1024×576 Widescreen", "1280x736" to "1280×736 Widescreen",
)

internal fun List<AiModel>.hasSize(id: String, size: String): Boolean = any { it.installed && it.id == id && it.size?.content == size }

internal fun ServerSettingsUiState.withModels(models: List<AiModel>): ServerSettingsUiState {
    val (installed, others) = models.partition { it.installed }
    return copy(installedModels = installed, downloadableModels = others.filter { it.id.isNotEmpty() }.sortedByDescending { it.recommended })
}

/** With the AI settings read again, if they could be. */
internal fun ServerSettingsUiState.withAiSettings(settings: JsonObject?): ServerSettingsUiState =
    if (settings == null) this else copy(server = JsonObject(server + (ServerSettingsGroup.AI.section to sanitizeSettings(ServerSettingsGroup.AI, settings))))

/**
 * Whether the server may still be installing a model although the request
 * failed: the connection dropped, or a proxy in front of it gave up waiting.
 */
internal fun mayStillBeInstalling(cause: Throwable): Boolean = when (cause) {
    // The server was never reached.
    is ConnectException, is UnknownHostException, is NoRouteToHostException, is SSLHandshakeException, is CloudflareAccessRequiredException -> false
    is IOException -> true
    is HttpException -> cause.code() in setOf(502, 504, 520, 522, 524)
    else -> false
}

internal fun downloadNote(download: ModelDownload): String {
    if (download.updating) {
        return when (download.step) {
            DownloadStep.RUNNING -> "Updating… This can take several minutes."
            DownloadStep.LOST -> "The connection dropped during the update. The server may still be working on it. This changes once it is done."
            DownloadStep.DONE -> "Updated." +
                (if (download.model.family == "face" && !download.model.active) " It is now the Face Model." else "") + reloadNote(download)
            DownloadStep.FAILED -> "Couldn't update it. ${download.error.orEmpty()}".trim()
        }
    }
    val name = "${download.model.label} · ${MODEL_SIZES.firstOrNull { it.first == download.size }?.second ?: download.size}"
    return when (download.step) {
        DownloadStep.RUNNING -> "Installing $name…"
        DownloadStep.LOST -> "The connection dropped while installing $name. The server may still be working on it. This updates once it is installed."
        DownloadStep.DONE -> "Installed $name." + if (download.model.family == "face") " It is now the Face Model." else " Choose it under Detection Model to use it." + reloadNote(download)
        DownloadStep.FAILED -> "Couldn't install $name. ${download.error.orEmpty()}".trim()
    }
}

private fun reloadNote(download: ModelDownload): String = download.error?.let { " The detector couldn't load it: $it" }.orEmpty()

/** Installs detection models on the server: which one, then for what size. */
@Composable
internal fun DownloadModelsSection(state: ServerSettingsUiState, viewModel: ServerSettingsViewModel) {
    if (state.downloadableModels.isEmpty()) return
    val download = state.modelDownload
    val enabled = !state.modelsBusy
    SettingsSection(title = "Download Models", icon = Icons.Filled.Download) {
        val families = listOf(
            Triple("object", "Download a Detection Model", "It isn't used until you choose it."),
            Triple("face", "Download a Face Model", "It becomes the Face Model straight away."),
        ).filter { (family) -> state.downloadableModels.any { it.family == family } }
        families.forEachIndexed { index, (family, title, use) ->
            if (index > 0) SettingsDivider()
            DownloadModelRow(
                title = title,
                subtitle = "This can take several minutes. $use",
                note = download?.takeIf { !it.updating && it.model.family == family }?.let(::downloadNote),
                models = state.downloadableModels.filter { it.family == family },
                installed = state.installedModels,
                enabled = enabled,
                onDownload = viewModel::downloadModel,
            )
        }
    }
}

@Composable
private fun DownloadModelRow(
    title: String,
    subtitle: String,
    note: String?,
    models: List<AiModel>,
    installed: List<AiModel>,
    enabled: Boolean,
    onDownload: (AiModel, String) -> Unit,
) {
    var choosing by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf<AiModel?>(null) }
    if (choosing) {
        SelectionDialog<String?>(
            title = title,
            options = models.map { it.id to if (it.recommended) "${it.label} (Recommended)" else it.label },
            selectedKey = null,
            onSelect = { id -> chosen = models.firstOrNull { it.id == id } },
            onDismiss = { choosing = false },
            notes = models.associate { model -> model.id to listOfNotNull(model.approxMb?.let { "About ${it.toInt()} MB." }, model.description).joinToString(" ") },
        )
    }
    chosen?.let { model ->
        SelectionDialog<String?>(
            title = "Size for ${model.label}",
            options = MODEL_SIZES,
            selectedKey = null,
            onSelect = { size -> size?.let { onDownload(model, it) } },
            onDismiss = { chosen = null },
            unavailable = MODEL_SIZES.filter { (size) -> installed.hasSize(model.id, size) }.associate { it.first to "Installed" },
        )
    }
    SettingsRow(title = title, subtitle = subtitle.takeIf { note == null }, value = note, enabled = enabled, onClick = { choosing = true })
}

private val PULL_NAME = SettingField(
    "model", "Model Name", FieldKind.TEXT,
    help = "The name of an Ollama model that can read pictures, such as gemma3:4b.",
)

/** Downloads vision models to the model server built into the camera server. */
@Composable
internal fun DownloadVisionModelSection(state: ServerSettingsUiState, checks: AiChecksViewModel, ai: AiChecksUiState) {
    // Servers without a built-in one don't say.
    val ollama = ai.ollama ?: return
    var choosing by remember { mutableStateOf(false) }
    var entering by remember { mutableStateOf(false) }
    if (choosing) {
        val suggested = ollama.suggested.filter { model -> ollama.models.none { tagged(it.name) == tagged(model.name) } }
        SelectionDialog(
            title = "Download a Vision Model",
            options = suggested.map { it.name to it.name } + (null to "Enter a Name…"),
            selectedKey = "",
            onSelect = { name -> if (name == null) entering = true else checks.pullModel(name) },
            onDismiss = { choosing = false },
            notes = suggested.associate {
                it.name to "${plainNumber(it.sizeGb.toString())} GB download, about ${plainNumber(it.memoryGb.toString())} GB of graphics memory. ${it.note}"
            },
        )
    }
    if (entering) ValueDialog(PULL_NAME, "", checks::pullModel, { entering = false })
    // An update is told of on the model's own row.
    val note = ai.pullError ?: if (ollama.pull.kind == "update") null else pullNote(ai, visionModels(state, ollama).map { it.path })
    SettingsSection(title = "Download Models", icon = Icons.Filled.Download) {
        SettingsRow(
            title = "Download a Vision Model",
            subtitle = when {
                ollama.reachable && note != null -> null
                ollama.reachable -> "To the server's own Ollama. It isn't used until you choose it."
                ollama.installed -> "The server's Ollama isn't answering. Start it on the web AI page."
                else -> "The server has no Ollama. Install it on the web AI page."
            },
            value = note,
            enabled = ollama.reachable && !ai.modelsBusy,
            onClick = { choosing = true },
        )
    }
}

/** The size of a vision model, counted in thousands as Ollama and its download sizes are. */
internal fun modelBytes(bytes: Long): String =
    if (bytes >= 1_000_000_000) String.format(Locale.US, "%.1f GB", bytes / 1e9) else "${bytes / 1_000_000} MB"

/** Ollama takes a name without a tag to mean the latest. */
internal fun tagged(name: String): String = if (':' in name) name else "$name:latest"

/** How a download or an update is going. [choices] are the models the Model setting offers. */
internal fun pullNote(ai: AiChecksUiState, choices: List<String>): String? {
    val ollama: OllamaStatus = ai.ollama ?: return null
    val pull = ollama.pull
    val name = pull.model ?: return null
    val updating = pull.kind == "update"
    if (pull.running) {
        val progress = if (pull.total > 0) {
            ": ${(pull.completed * 100 / pull.total).coerceIn(0, 100)}% (${modelBytes(pull.completed)} of ${modelBytes(pull.total)})"
        } else {
            "…"
        }
        return "${if (updating) "Updating" else "Downloading"} $name$progress"
    }
    if (!ai.pulled) return null
    if (pull.ok != true) return "Couldn't ${if (updating) "update" else "download"} $name. ${pull.error.orEmpty()}".trim()
    if (updating) return "Updated $name."
    val model = ollama.models.firstOrNull { tagged(it.name) == tagged(name) }
    return "Downloaded $name. " + when {
        model?.vision == false -> "It can't read pictures, so it can't be used here."
        choices.any { tagged(it) == tagged(name) } -> "Choose it under Model to use it."
        else -> "To use it, set Server URL to ${ollama.url} and Model to $name."
    }
}
