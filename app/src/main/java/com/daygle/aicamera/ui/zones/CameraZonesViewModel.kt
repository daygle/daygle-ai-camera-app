package com.daygle.aicamera.ui.zones

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.daygle.aicamera.data.CameraRepository
import com.daygle.aicamera.data.FACE
import com.daygle.aicamera.data.MOTION
import com.daygle.aicamera.data.Zone
import com.daygle.aicamera.data.ZonePoint
import com.daygle.aicamera.data.ZoneRule
import com.daygle.aicamera.data.ZoneSave
import com.daygle.aicamera.data.ZonedCamera
import com.daygle.aicamera.data.serverErrorDetail
import com.daygle.aicamera.ui.friendlyMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import retrofit2.HttpException
import javax.inject.Inject

/** What touching the picture does. */
internal enum class PictureMode { VIEW, SHAPE, DRAW }

/** The camera that is open. [camera] holds its zones as the server has them, [zones] as they are on screen. */
internal data class ZonesEditor(
    val camera: ZonedCamera,
    val zones: List<Zone> = camera.zones,
    /** The zone that is open, if any. */
    val zone: Int? = null,
    /** The rule of it that is open, if any. */
    val rule: Int? = null,
    val mode: PictureMode = PictureMode.VIEW,
    /** The corners drawn so far, while drawing. */
    val drawing: List<ZonePoint> = emptyList(),
    /** The corner last touched while editing the shape. */
    val corner: Int? = null,
    val history: List<List<Zone>> = emptyList(),
) {
    val changed: Boolean get() = zones != camera.zones
    val openZone: Zone? get() = zone?.let(zones::getOrNull)
    val openRule: ZoneRule? get() = rule?.let { openZone?.rules?.getOrNull(it) }

    /** [edited] zones on screen. A drag [continues] the change it began, so it is undone in one go. */
    fun with(edited: List<Zone>, continues: Boolean = false): ZonesEditor = when {
        edited == zones -> this
        continues -> copy(zones = edited)
        else -> copy(zones = edited, history = history + listOf(zones))
    }

    fun withOpenZone(continues: Boolean = false, change: (Zone) -> Zone): ZonesEditor {
        val index = zone ?: return this
        return with(zones.mapIndexed { i, zone -> if (i == index) change(zone) else zone }, continues)
    }

    fun withOpenRule(change: (ZoneRule) -> ZoneRule): ZonesEditor {
        val index = rule ?: return this
        return withOpenZone { it.withRule(index, change(it.rules[index])) }
    }

    fun undo(): ZonesEditor {
        val before = history.lastOrNull() ?: return this
        val undone = copy(zones = before, history = history.dropLast(1), corner = null)
        // What is open may be what the undone change added.
        val sameZones = before.map { it.id } == zones.map { it.id }
        val sameRules = sameZones && undone.openZone?.rules?.size == openZone?.rules?.size
        return undone.copy(
            zone = zone.takeIf { sameZones },
            rule = rule.takeIf { sameRules },
            mode = if (sameZones) mode else PictureMode.VIEW,
        )
    }

    /** A new zone over [points], opened to be named and given something to detect. */
    fun withNewZone(points: List<ZonePoint>, now: Long): ZonesEditor =
        with(zones + Zone.new(points, zones, now)).copy(zone = zones.size, mode = PictureMode.VIEW, drawing = emptyList())

    fun withoutOpenZone(): ZonesEditor =
        with(zones.filterIndexed { i, _ -> i != zone }).copy(zone = null, rule = null, corner = null, mode = PictureMode.VIEW)

    /** The rule for [label] opened, made first if there is none ([MOTION] and [FACE] have one at most). */
    fun openingRule(label: String, now: Long): ZonesEditor {
        val rules = openZone?.rules ?: return this
        val existing = rules.indexOfFirst { it.label == label }.takeIf { it >= 0 && (label == MOTION || label == FACE) }
        if (existing != null) return copy(rule = existing)
        return withOpenZone { it.withRules(rules + ZoneRule.new(label, now)) }.copy(rule = rules.size)
    }

    fun withoutOpenRule(): ZonesEditor =
        withOpenZone { zone -> zone.withRules(zone.rules.filterIndexed { i, _ -> i != rule }) }.copy(rule = null)

    /** The corners drawn made the open zone's new shape, or a new zone. */
    fun finishDrawing(now: Long): ZonesEditor = when {
        drawing.size < 3 -> this
        zone == null -> withNewZone(drawing, now)
        else -> withOpenZone { it.withPoints(drawing) }.copy(mode = PictureMode.VIEW, drawing = emptyList())
    }

    fun withoutCorner(): ZonesEditor {
        val index = corner ?: return this
        val points = openZone?.points ?: return this
        if (points.size <= 3) return this
        return withOpenZone { it.withPoints(points.filterIndexed { i, _ -> i != index }) }.copy(corner = null)
    }

    /** One step back, or null when that leaves the camera. */
    fun back(): ZonesEditor? = when {
        mode != PictureMode.VIEW -> copy(mode = PictureMode.VIEW, drawing = emptyList(), corner = null)
        rule != null -> copy(rule = null)
        zone != null -> copy(zone = null)
        else -> null
    }

    /** As before the changes, on the page that is open if that still exists. */
    fun discarded(): ZonesEditor {
        val index = camera.zones.indexOfFirst { it.id == openZone?.id }.takeIf { it >= 0 }
        return ZonesEditor(camera, zone = index)
    }

    /** With what the server stored, on the page that is open. */
    fun saved(camera: ZonedCamera): ZonesEditor {
        val index = camera.zones.indexOfFirst { it.id == openZone?.id }.takeIf { it >= 0 }
        return ZonesEditor(camera, zone = index, rule = rule?.takeIf { index != null && it in camera.zones[index].rules.indices })
    }
}

internal data class CameraZonesUiState(
    val loading: Boolean = true,
    /** Why the cameras could not be read. */
    val error: String? = null,
    val cameras: List<ZonedCamera> = emptyList(),
    val editor: ZonesEditor? = null,
    /** The open camera's picture, taken when it was opened. */
    val pictureUrl: String? = null,
    /** The objects and groups a zone can detect; null until they are known. */
    val labels: List<String>? = null,
    val labelsError: String? = null,
    val saving: Boolean = false,
    val saveError: String? = null,
    /** The save was held back, as the server has newer versions of the same zones. */
    val changedElsewhere: Boolean = false,
    val message: String? = null,
)

/**
 * Admins only: each camera's zones, as on the web Zones page. They are drawn
 * on the camera's picture and hold what is detected there. All of a camera's
 * zones are saved together.
 */
@HiltViewModel
class CameraZonesViewModel @Inject constructor(
    private val repository: CameraRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(CameraZonesUiState())
    internal val state: StateFlow<CameraZonesUiState> = _state.asStateFlow()

    init {
        load()
    }

    fun load() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            repository.zonedCameras()
                .onSuccess { cameras -> _state.update { it.copy(loading = false, cameras = cameras) } }
                .onFailure { error -> _state.update { it.copy(loading = false, error = zonesErrorMessage(error)) } }
        }
        loadLabels()
    }

    fun loadLabels() {
        _state.update { it.copy(labelsError = null) }
        viewModelScope.launch {
            repository.detectableLabels()
                .onSuccess { labels -> _state.update { it.copy(labels = labels) } }
                .onFailure { error -> _state.update { it.copy(labelsError = zonesErrorMessage(error)) } }
        }
    }

    fun openCamera(camera: ZonedCamera) = _state.update {
        it.copy(editor = ZonesEditor(camera), pictureUrl = picture(camera), saveError = null)
    }

    fun refreshPicture() = _state.update { it.copy(pictureUrl = it.editor?.camera?.let(::picture)) }

    private fun picture(camera: ZonedCamera): String? = repository.snapshotUrl(camera.id, System.currentTimeMillis())

    fun closeCamera() = _state.update { it.copy(editor = null, saveError = null) }

    /** Change what is on screen. Nothing is sent until [save]. */
    internal fun edit(change: (ZonesEditor) -> ZonesEditor) = _state.update { state ->
        if (state.saving) state else state.copy(editor = state.editor?.let(change), saveError = null)
    }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    fun save() {
        val editor = _state.value.editor ?: return
        if (_state.value.saving || !editor.changed) return
        _state.update { it.copy(saving = true, saveError = null) }
        viewModelScope.launch {
            val result = repository.saveZones(editor.camera, editor.zones)
            _state.update { state ->
                val idle = state.copy(saving = false)
                when (val saved = result.getOrNull()) {
                    is ZoneSave.Saved -> idle.withCamera(saved.camera)
                        .copy(editor = editor.saved(saved.camera), message = "Zones saved for ${saved.camera.name}.")
                    ZoneSave.ChangedElsewhere -> idle.copy(changedElsewhere = true)
                    ZoneSave.CameraGone -> idle.copy(saveError = "This camera is no longer on the server.")
                    null -> idle.copy(saveError = zonesErrorMessage(result.exceptionOrNull()!!))
                }
            }
        }
    }

    fun keepEditing() = _state.update { it.copy(changedElsewhere = false) }

    /** Give up the changes on screen for the zones the server has now. */
    fun loadLatest() {
        val editor = _state.value.editor ?: return
        _state.update { it.copy(changedElsewhere = false, saving = true) }
        viewModelScope.launch {
            val result = repository.zonedCameras()
            _state.update { state ->
                val camera = result.getOrNull()?.firstOrNull { it.id == editor.camera.id }
                val idle = state.copy(saving = false)
                when {
                    camera != null -> idle.withCamera(camera).copy(editor = editor.copy(rule = null).saved(camera))
                    result.isSuccess -> idle.copy(saveError = "This camera is no longer on the server.")
                    else -> idle.copy(saveError = zonesErrorMessage(result.exceptionOrNull()!!))
                }
            }
        }
    }

    private fun CameraZonesUiState.withCamera(camera: ZonedCamera) =
        copy(cameras = cameras.map { if (it.id == camera.id) camera else it })
}

internal fun zonesErrorMessage(error: Throwable): String = when ((error as? HttpException)?.code()) {
    403 -> "Only administrators can change camera zones."
    else -> serverErrorDetail(error) ?: error.friendlyMessage()
}
