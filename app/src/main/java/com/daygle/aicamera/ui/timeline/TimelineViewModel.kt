package com.daygle.aicamera.ui.timeline

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.daygle.aicamera.data.CameraRepository
import com.daygle.aicamera.data.model.Recording
import com.daygle.aicamera.data.model.TimelineCamera
import com.daygle.aicamera.data.model.TimelineResponse
import com.daygle.aicamera.data.model.TimelineSegmentDto
import com.daygle.aicamera.data.model.objectId
import com.daygle.aicamera.data.model.soundId
import com.daygle.aicamera.ui.friendlyMessage
import com.daygle.aicamera.ui.isContinuous
import com.daygle.aicamera.ui.isMotion
import com.daygle.aicamera.ui.isSound
import com.daygle.aicamera.ui.library.endOfDayIso
import com.daygle.aicamera.ui.library.startOfDayIso
import com.daygle.aicamera.ui.parseTimestamp
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import retrofit2.HttpException
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject

data class TimelineSegment(
    val recordingId: Int,
    val startMinute: Float,
    val durationMinutes: Float,
    /** The sound or object the clip is called after, for its colour. */
    val label: String? = null,
)

data class TimelineReady(
    val date: LocalDate,
    val startTime: LocalTime = LocalTime.MIN,
    val endTime: LocalTime = LocalTime.MAX,
    val objectSegments: List<TimelineSegment>,
    val soundSegments: List<TimelineSegment>,
    val motionSegments: List<TimelineSegment>,
    val refreshing: Boolean = false,
    /** Only clips that fired an alert are shown. */
    val alertOnly: Boolean = false,
    /** Always-on recording that no event started. */
    val continuousSegments: List<TimelineSegment> = emptyList(),
    /** The cameras that can be picked; empty on servers without the timeline endpoint. */
    val cameras: List<TimelineCamera> = emptyList(),
    /** The camera shown, or null for all of them. */
    val cameraId: String? = null,
    /** Only clips with this object, sound, group or AI tag are shown. */
    val filter: TimelineFilter = TimelineFilter(),
    /** What the shown cameras' clips can be filtered by. */
    val options: TimelineOptions = TimelineOptions(),
) {
    val allSegments: List<TimelineSegment>
        get() = objectSegments + soundSegments + motionSegments + continuousSegments
}

/** One day's clips, with the camera each server response was for. */
internal data class TimelineDay(
    val cameras: List<TimelineCamera>,
    /** Camera id -> its clips. */
    val recordings: Map<String, List<TimelineSegmentDto>>,
    /** The server's object groups -> their members. */
    val groups: Map<String, List<String>> = emptyMap(),
) {
    /** Recording id -> what the clip shows; read once for the day, as every filter change needs it. */
    val contents: Map<Int, ClipContents> by lazy {
        recordings.values.flatten().associate { it.id to it.contents() }
    }

    /** The clips of [cameraId], or of every camera when it is null, oldest first. */
    fun clips(cameraId: String?): List<TimelineSegmentDto> =
        (if (cameraId != null) recordings[cameraId].orEmpty() else recordings.values.flatten())
            .sortedBy { it.timelineStartSeconds }
}

/**
 * Load a day for every camera. The server answers for one camera at a time
 * (its first when none is named) and lists the others beside it, so the first
 * answer says which to ask for next. One camera failing fails the day: a
 * timeline that leaves a camera out without saying so reads as "nothing happened".
 */
internal suspend fun loadTimelineDay(
    fetch: suspend (cameraId: String?) -> Result<TimelineResponse>,
): Result<TimelineDay> {
    val first = fetch(null).getOrElse { return Result.failure(it) }
    val firstId = first.camera?.id.orEmpty()
    val others = coroutineScope {
        first.cameras.map { it.id }.filter { it.isNotEmpty() && it != firstId }.distinct()
            .map { id -> async { id to fetch(id) } }.awaitAll()
    }
    val recordings = linkedMapOf(firstId to first.recordings)
    for ((id, result) in others) {
        recordings[id] = result.getOrElse { return Result.failure(it) }.recordings
    }
    return Result.success(TimelineDay(first.cameras, recordings, first.labelGroups))
}

sealed interface TimelineUiState {
    data object Loading : TimelineUiState
    data class Error(val message: String) : TimelineUiState
    data class Ready(val data: TimelineReady) : TimelineUiState
}

/**
 * Loads timeline data via the server's `GET /api/recordings/timeline`, which
 * pre-clamps recordings to the selected day in the requested timezone and
 * precomputes each bar's seconds-from-midnight. Falls back to the local
 * grouping over `GET /api/recordings` when the timeline endpoint is
 * unavailable (older server), so the screen degrades gracefully. Every
 * camera's clips are loaded, and picking a camera narrows them in the app.
 */
@HiltViewModel
class TimelineViewModel @Inject constructor(
    private val repository: CameraRepository
) : ViewModel() {

    private val _state = MutableStateFlow<TimelineUiState>(TimelineUiState.Loading)
    val state: StateFlow<TimelineUiState> = _state.asStateFlow()

    private var selectedDate: LocalDate = LocalDate.now()
    private var startTime: LocalTime = LocalTime.MIN
    private var endTime: LocalTime = LocalTime.MAX
    private var alertOnly: Boolean = false
    private var cameraId: String? = null
    private var filter = TimelineFilter()
    private var loadJob: Job? = null

    // The last loaded day, kept so Alert Only, a camera, an object or a time range re-filters it
    // locally instead of refetching (the server flags alerted clips per segment).
    private var lastTimeline: TimelineDay? = null
    private var lastRecordings: List<Recording>? = null

    init {
        load()
    }

    fun setDate(date: LocalDate) {
        selectedDate = date
        load()
    }

    fun setTimeRange(start: LocalTime, end: LocalTime) {
        startTime = start
        endTime = end
        refilter()
    }

    fun setAlertOnly(value: Boolean) {
        alertOnly = value
        refilter()
    }

    /** Show one camera, or all of them when [id] is null. */
    fun setCamera(id: String?) {
        cameraId = id
        refilter()
    }

    /** Show only clips with this object, sound or group; picking it again clears it. */
    fun toggleLabel(label: String) {
        filter = filter.copy(label = label.takeIf { it != filter.label })
        refilter()
    }

    fun toggleAiTag(tag: String) {
        filter = filter.copy(aiTag = tag.takeIf { it != filter.aiTag })
        refilter()
    }

    fun clearFilter() {
        filter = TimelineFilter()
        refilter()
    }

    private fun refilter() {
        val rebuilt = lastTimeline?.let(::buildReady) ?: lastRecordings?.let(::buildReadyFromRecordings)
        _state.update { current ->
            when {
                rebuilt != null && current is TimelineUiState.Ready ->
                    TimelineUiState.Ready(rebuilt.copy(refreshing = current.data.refreshing))
                current is TimelineUiState.Ready ->
                    TimelineUiState.Ready(
                        current.data.copy(
                            alertOnly = alertOnly,
                            cameraId = cameraId,
                            filter = filter,
                            startTime = startTime,
                            endTime = endTime,
                        )
                    )
                else -> current
            }
        }
    }

    fun load() {
        // Do not rebuild the old day's rows under the new date while loading.
        lastTimeline = null
        lastRecordings = null
        _state.update { current ->
            if (current is TimelineUiState.Ready) {
                TimelineUiState.Ready(
                    current.data.copy(
                        refreshing = true,
                        date = selectedDate,
                        startTime = startTime,
                        endTime = endTime,
                    )
                )
            } else {
                TimelineUiState.Loading
            }
        }

        // Switching days quickly must not let an older, slower response
        // overwrite the day the user is now looking at.
        loadJob?.cancel()
        repository.refreshLabelColors()
        loadJob = viewModelScope.launch {
            val timelineResult = loadTimelineDay { camera ->
                repository.recordingsTimeline(
                    cameraId = camera,
                    day = selectedDate.format(DAY_FORMAT),
                    tzOffsetMinutes = tzOffsetMinutes(selectedDate),
                )
            }
            val timeline = timelineResult.getOrNull()
            val timelineError = timelineResult.exceptionOrNull()
            if (timeline != null) {
                lastTimeline = timeline
                lastRecordings = null
                _state.value = TimelineUiState.Ready(buildReady(timeline))
            } else if (!(timelineError is HttpException && timelineError.code() == 404)) {
                // Offline, timed out, signed out...: the fallback would fail
                // the same way, so report this error instead of a second request.
                _state.value = TimelineUiState.Error(timelineError?.friendlyMessage() ?: "Unknown error")
            } else {
                // Older server without the timeline endpoint: group the day's
                // recordings client-side. Asking for that day (not just the
                // newest page) keeps earlier days from showing as empty.
                val recordingsResult = repository.recordingsBetween(
                    since = startOfDayIso(selectedDate),
                    until = endOfDayIso(selectedDate),
                )
                if (recordingsResult.isSuccess) {
                    lastTimeline = null
                    lastRecordings = recordingsResult.getOrThrow()
                    _state.value = TimelineUiState.Ready(
                        buildReadyFromRecordings(recordingsResult.getOrThrow())
                    )
                } else {
                    _state.value = TimelineUiState.Error(
                        recordingsResult.exceptionOrNull()?.friendlyMessage() ?: "Unknown error"
                    )
                }
            }
        }
    }

    private fun buildReady(timeline: TimelineDay): TimelineReady {
        val objects = mutableListOf<TimelineSegment>()
        val sounds = mutableListOf<TimelineSegment>()
        val motions = mutableListOf<TimelineSegment>()
        val continuous = mutableListOf<TimelineSegment>()
        // A picked camera that has since been removed must not hide the rest.
        if (timeline.cameras.none { it.id == cameraId }) cameraId = null

        val clips = timeline.clips(cameraId)
        clips.forEach { dto ->
            if (alertOnly && !dto.alerted) return@forEach
            if (!filter.matches(timeline.contents.getValue(dto.id), timeline.groups)) return@forEach
            val segment = dto.toSegment() ?: return@forEach
            if (!inTimeRange(segment.startMinute * 60f)) return@forEach
            when {
                dto.isSound() -> sounds.add(segment)
                dto.isContinuous() -> continuous.add(segment)
                dto.isMotion() -> motions.add(segment)
                else -> objects.add(segment)
            }
        }

        return TimelineReady(
            date = selectedDate,
            startTime = startTime,
            endTime = endTime,
            objectSegments = objects,
            soundSegments = sounds,
            motionSegments = motions,
            alertOnly = alertOnly,
            continuousSegments = continuous,
            cameras = timeline.cameras,
            cameraId = cameraId,
            filter = filter,
            options = timelineOptions(clips.map { timeline.contents.getValue(it.id) }, timeline.groups, filter),
        )
    }

    private fun buildReadyFromRecordings(recordings: List<Recording>): TimelineReady {
        val zone = ZoneId.systemDefault()
        val objects = mutableListOf<TimelineSegment>()
        val sounds = mutableListOf<TimelineSegment>()
        val motions = mutableListOf<TimelineSegment>()
        val continuous = mutableListOf<TimelineSegment>()

        val contents = recordings.map { it.contents() }

        recordings.forEachIndexed { index, recording ->
            if (alertOnly && recording.events.none { it.alerted }) return@forEachIndexed
            if (!filter.matches(contents[index], emptyMap())) return@forEachIndexed
            val startTs = parseTimestamp(recording.startedAt) ?: return@forEachIndexed

            // Normalize to the device's local zone so the day boundary, the
            // time-range filter, and the on-screen position all agree, no matter
            // what offset the server timestamp carries.
            val localTs = startTs.atZoneSameInstant(zone)

            if (localTs.toLocalDate() != selectedDate) return@forEachIndexed

            val time = localTs.toLocalTime()
            if (time.isBefore(startTime) || time.isAfter(endTime)) return@forEachIndexed

            val segment = TimelineSegment(
                recordingId = recording.id,
                startMinute = time.toSecondOfDay() / 60f,
                durationMinutes = (recording.durationSeconds / 60.0).coerceAtLeast(1.0).toFloat(),
                label = if (recording.isSound()) soundId(listOf(recording.triggerLabel) + recording.labels) else objectId(listOf(recording.topLabel)),
            )

            when {
                recording.isSound() -> sounds.add(segment)
                recording.isContinuous() -> continuous.add(segment)
                recording.isMotion() -> motions.add(segment)
                else -> objects.add(segment)
            }
        }

        return TimelineReady(
            date = selectedDate,
            startTime = startTime,
            endTime = endTime,
            objectSegments = objects,
            soundSegments = sounds,
            motionSegments = motions,
            alertOnly = alertOnly,
            continuousSegments = continuous,
            filter = filter,
            options = timelineOptions(contents, emptyMap(), filter),
        )
    }

    /**
     * Client-side complement to the server's day clamp: narrows segments to
     * the selected [startTime]/[endTime] window (no-op for the full day).
     */
    private fun inTimeRange(startSeconds: Float): Boolean {
        if (startTime != LocalTime.MIN && startSeconds < startTime.toSecondOfDay()) return false
        if (endTime != LocalTime.MAX && startSeconds > endTime.toSecondOfDay()) return false
        return true
    }

    private fun TimelineSegmentDto.toSegment(): TimelineSegment? {
        if (timelineDurationSeconds <= 0.0) return null
        return TimelineSegment(
            recordingId = id,
            startMinute = (timelineStartSeconds / 60.0).toFloat(),
            durationMinutes = (timelineDurationSeconds / 60.0).coerceAtLeast(1.0).toFloat(),
            label = (listOf(triggerLabel) + labels.sortedByDescending { labelConfidences[it] ?: 0.0 })
                .let { if (isSound()) soundId(it) else objectId(it) },
        )
    }

    /**
     * Device timezone as minutes east of UTC, negated to match the server's
     * `tz_offset_minutes` convention (JS `getTimezoneOffset()`: positive west
     * of UTC). The server turns it into `timezone(timedelta(minutes=-value))`.
     *
     * The offset is taken for the selected [day], not for "now": across a
     * daylight-saving change the two differ by an hour, which would shift
     * every bar (and the day boundary) when browsing past days. Noon is used
     * because DST transitions happen in the early hours, so it reflects the
     * offset in effect for most of that day.
     */
    private fun tzOffsetMinutes(day: LocalDate): Int =
        -day.atTime(LocalTime.NOON).atZone(ZoneId.systemDefault()).offset.totalSeconds / 60

    companion object {
        private val DAY_FORMAT: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE
    }
}
