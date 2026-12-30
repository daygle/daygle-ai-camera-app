package com.daygle.aicamera.ui.recordings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.daygle.aicamera.data.CameraRepository
import com.daygle.aicamera.data.model.Camera
import com.daygle.aicamera.data.model.FaceFacets
import com.daygle.aicamera.data.model.FalsePositiveFilter
import com.daygle.aicamera.data.model.GroupFacet
import com.daygle.aicamera.data.model.LibraryFacets
import com.daygle.aicamera.data.model.LibraryQuery
import com.daygle.aicamera.data.model.Recording
import com.daygle.aicamera.data.model.aiTags
import com.daygle.aicamera.data.model.forServer
import com.daygle.aicamera.data.model.isSoundLabel
import com.daygle.aicamera.data.model.serverFiltersTagsApart
import com.daygle.aicamera.ui.isContinuous
import com.daygle.aicamera.ui.isMotion
import com.daygle.aicamera.ui.isSound
import com.daygle.aicamera.ui.library.LibraryPager
import com.daygle.aicamera.ui.library.RecordingSaveActions
import com.daygle.aicamera.ui.library.TodayWindow
import com.daygle.aicamera.ui.library.endOfDayIso
import com.daygle.aicamera.ui.library.isIdQuery
import com.daygle.aicamera.ui.library.startOfDayIso
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

enum class SortOrder(val label: String) {
    NEWEST("Newest"),
    OLDEST("Oldest"),
}

/**
 * Filters for the Recordings list, which opens on today. Search, time period, camera, label, face
 * and sort run on the server over the whole time period; camera, label and face
 * are single choices to match. Type and trigger apply to the loaded pages.
 */
data class RecordingsFilter(
    val query: String = "",
    val dateStart: LocalDate? = LocalDate.now(),
    val dateEnd: LocalDate? = LocalDate.now(),
    val selectedModes: Set<String> = emptySet(),
    val selectedCameras: Set<String> = emptySet(),
    val selectedTriggerTypes: Set<String> = emptySet(),
    val selectedLabels: Set<String> = emptySet(),
    /** What the AI model named; combines with [selectedLabels]. */
    val aiTag: String? = null,
    val face: String? = null,
    /** Hide false positives, or show only them; null = all. */
    val falsePositive: FalsePositiveFilter? = null,
    val sortOrder: SortOrder = SortOrder.NEWEST,
) {
    fun activeCount(): Int {
        var count = 0
        if (query.isNotBlank()) count++
        count += selectedModes.size
        count += selectedCameras.size
        count += selectedTriggerTypes.size
        count += selectedLabels.size
        if (aiTag != null) count++
        if (face != null) count++
        if (falsePositive != null) count++
        return count
    }

    fun toQuery(): LibraryQuery = LibraryQuery(
        query = query,
        since = startOfDayIso(dateStart).takeUnless { isIdQuery(query) },
        until = endOfDayIso(dateEnd).takeUnless { isIdQuery(query) },
        cameraId = selectedCameras.firstOrNull(),
        label = selectedLabels.firstOrNull(),
        aiTag = aiTag,
        face = face,
        oldestFirst = sortOrder == SortOrder.OLDEST,
        falsePositive = falsePositive,
    )
}

data class RecordingsReady(
    /** Every recording loaded so far for the current server-side filters. */
    val recordings: List<Recording>,
    /** [recordings] after the in-app filters (type, trigger). */
    val filtered: List<Recording>,
    val cameras: List<Camera> = emptyList(),
    val filter: RecordingsFilter = RecordingsFilter(),
    val refreshing: Boolean = false,
    val hasMore: Boolean = false,
    val loadingMore: Boolean = false,
    val loadMoreError: String? = null,
    /** Label and face options for the time window; null on servers without facets. */
    val facets: LibraryFacets? = null,
) {
    val availableModes: List<String> = listOf("Object", "Sound", "Motion", "Continuous")

    // Derived collections are lazy: the Ready state is rebuilt on every change.

    /** Configured cameras, falling back to those seen in loaded recordings. */
    val availableCameras: List<String> by lazy {
        cameras.map { it.id }.ifEmpty {
            recordings.mapNotNull { it.source }.filter { it != "sound" && it != "rtsp" }.distinct().sorted()
        }
    }

    val availableTriggerTypes: List<String> by lazy {
        recordings.mapNotNull { it.triggerType }.distinct().sorted()
    }

    val availableLabels: List<String> by lazy {
        facets?.labels?.filter { !it.ai }?.map { it.value }
            ?: recordings.flatMap { it.labels }.distinct().sorted()
    }

    /** Objects the AI model tagged on clips, apart from detector labels. */
    val availableAiTags: List<String> by lazy {
        facets?.aiTags?.map { it.value }
            ?: facets?.labels?.filter { it.ai }?.map { it.value }
            ?: recordings.flatMap { it.aiTags() }.distinct().filter { it !in availableLabels }.sorted()
    }

    val availableObjectLabels: List<String> by lazy { availableLabels.filter { !isSoundLabel(it) } }
    val availableSoundLabels: List<String> by lazy { availableLabels.filter { isSoundLabel(it) } }
    val selectedAiTag: String? get() = filter.aiTag
    val availableGroups: List<GroupFacet> get() = facets?.groups.orEmpty()
    val faceFacets: FaceFacets? get() = facets?.faces
}

sealed interface RecordingsUiState {
    data object Loading : RecordingsUiState
    data class Error(val message: String) : RecordingsUiState
    data class Ready(val data: RecordingsReady) : RecordingsUiState
}

@HiltViewModel
class RecordingsViewModel @Inject constructor(
    private val repository: CameraRepository,
) : ViewModel() {

    private val _state = MutableStateFlow<RecordingsUiState>(RecordingsUiState.Loading)
    val state: StateFlow<RecordingsUiState> = _state.asStateFlow()

    val recordingSave = RecordingSaveActions(viewModelScope, repository)

    private var filter = RecordingsFilter()
    private val todayWindow = TodayWindow()
    private var savedOnly = false
    private var initialized = false
    private var needsSavedRefresh = false
    private var cameras: List<Camera> = emptyList()
    private var facets: LibraryFacets? = null

    /** Whether the server filters AI tags apart from detected objects; null until it has answered. */
    private var tagsApart: Boolean? = null

    private val pager = LibraryPager<Recording>(viewModelScope, idOf = { it.id }) { publish() }
    private var queryJob: Job? = null
    private var facetsJob: Job? = null

    /** Saved scroll index so returning from PlayerScreen restores the list position. */
    var scrollIndex by mutableIntStateOf(0)
        private set

    fun saveScrollIndex(index: Int) {
        scrollIndex = index
    }

    init {
        viewModelScope.launch {
            repository.recordingSavedChanges.collect { change ->
                if (!initialized) return@collect
                if (savedOnly) {
                    if (visible) reloadRecordings() else needsSavedRefresh = true
                } else {
                    val recording = pager.snapshot.items.firstOrNull { it.id == change.id }
                    if (recording != null) pager.replace(listOf(recording.copy(isSaved = change.isSaved)))
                }
            }
        }
    }

    fun open(savedOnly: Boolean) {
        if (initialized) return
        initialized = true
        this.savedOnly = savedOnly
        filter = defaultFilter()
        load()
    }

    /** Recordings open on today; Saved Videos, kept for good, on all of them. */
    private fun defaultFilter(): RecordingsFilter =
        if (savedOnly) RecordingsFilter(dateStart = null, dateEnd = null) else RecordingsFilter()

    /** Move a list showing "today" on to the new day; true when it was (and is reloading). */
    private fun followToday(): Boolean {
        val today = todayWindow.rolledOver(filter.dateStart, filter.dateEnd) ?: return false
        setDateRange(today, today)
        return true
    }

    /** Reload cameras, filter options and the first page (pull-to-refresh). */
    fun load() {
        todayWindow.rolledOver(filter.dateStart, filter.dateEnd)?.let { today ->
            filter = filter.copy(dateStart = today, dateEnd = today)
        }
        viewModelScope.launch {
            repository.cameras().onSuccess {
                cameras = it
                publish()
            }
        }
        loadFacets()
        reloadRecordings()
    }

    fun loadMore() = pager.loadMore()

    /** True while the screen is resumed; rows being prepared are only re-checked then. */
    private var visible = false

    /** The screen resumed: start re-checking clips the server is still writing. */
    fun onScreenResumed() {
        visible = true
        if (initialized && followToday()) return
        if (needsSavedRefresh) {
            needsSavedRefresh = false
            reloadRecordings()
        } else {
            refreshProcessing()
        }
    }

    /** The screen paused: stop re-checking. */
    fun onScreenPaused() {
        visible = false
        pager.cancelStaleRefresh()
    }

    /**
     * While a loaded clip is still being written ("Processing"), re-check it
     * every few seconds so its row becomes playable on its own, with its final
     * duration, instead of waiting for a pull-to-refresh.
     */
    private fun refreshProcessing() {
        if (!visible) return
        pager.refreshStale(isStale = { !it.mediaReady }, fetchOne = repository::recording)
    }

    private fun reloadRecordings() {
        val query = filter.toQuery().forServer(tagsApart)
        repository.refreshLabelColors()
        pager.reload({ cursor -> repository.recordingsPage(query, cursor, savedOnly) })
    }

    private fun loadFacets() {
        val since = startOfDayIso(filter.dateStart)
        val until = endOfDayIso(filter.dateEnd)
        facetsJob?.cancel()
        facetsJob = viewModelScope.launch {
            facets = repository.libraryFacets("recordings", since, until).getOrNull()
            val assumed = tagsApart ?: true
            val apart = serverFiltersTagsApart(tagsApart, facets)
            tagsApart = apart
            if (apart != assumed && (filter.aiTag != null || filter.selectedLabels.isNotEmpty())) {
                // One choice at a time on an older server; the tag is the one it can take as the label.
                if (!apart && filter.aiTag != null) filter = filter.copy(selectedLabels = emptySet())
                reloadRecordings()
            }
            publish()
        }
    }

    /** Search runs on the server, so wait for a pause in typing before reloading. */
    fun setQuery(query: String) {
        filter = filter.copy(query = query)
        publish()
        queryJob?.cancel()
        queryJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS)
            reloadRecordings()
        }
    }

    fun setDateRange(start: LocalDate?, end: LocalDate?) {
        updateFilter { it.copy(dateStart = start, dateEnd = end) }
        loadFacets()
    }

    fun toggleCamera(cameraId: String) = updateFilter {
        it.copy(selectedCameras = if (cameraId in it.selectedCameras) emptySet() else setOf(cameraId))
    }

    fun toggleMode(mode: String) = updateLocalFilter { current ->
        val selected = current.selectedModes.toMutableSet()
        if (!selected.add(mode)) selected.remove(mode)
        current.copy(selectedModes = selected)
    }

    fun toggleTriggerType(type: String) = updateLocalFilter { current ->
        val selected = current.selectedTriggerTypes.toMutableSet()
        if (!selected.add(type)) selected.remove(type)
        current.copy(selectedTriggerTypes = selected)
    }

    fun toggleLabel(label: String) = updateFilter {
        it.copy(selectedLabels = if (label in it.selectedLabels) emptySet() else setOf(label), aiTag = it.aiTag.takeIf { tagsApart != false })
    }

    fun toggleAiTag(tag: String) {
        updateFilter {
            val chosen = if (tag == it.aiTag) null else tag
            it.copy(aiTag = chosen, selectedLabels = if (tagsApart == false) emptySet() else it.selectedLabels)
        }
    }

    fun setFace(face: String?) = updateFilter { it.copy(face = face) }

    fun setFalsePositive(value: FalsePositiveFilter?) = updateFilter { it.copy(falsePositive = value) }

    fun setSortOrder(sortOrder: SortOrder) = updateFilter { it.copy(sortOrder = sortOrder) }

    /** Back to the period the list opens on, with no filters. */
    fun clearFilters() {
        updateFilter { defaultFilter() }
        loadFacets()
    }

    /** A filter the server applies: reload from the first page. */
    private fun updateFilter(transform: (RecordingsFilter) -> RecordingsFilter) {
        val next = transform(filter)
        if (next == filter) return
        queryJob?.cancel()
        filter = next
        publish()
        reloadRecordings()
    }

    /** A filter applied to the loaded pages only. */
    private fun updateLocalFilter(transform: (RecordingsFilter) -> RecordingsFilter) {
        filter = transform(filter)
        publish()
    }

    private fun publish() {
        val page = pager.snapshot
        if (page.initialLoading && _state.value !is RecordingsUiState.Ready) {
            _state.value = RecordingsUiState.Loading
            return
        }
        val error = page.error
        if (error != null) {
            _state.value = RecordingsUiState.Error(error)
            return
        }
        val filtered = applyLocalFilters(page.items, filter)
        _state.value = RecordingsUiState.Ready(
            RecordingsReady(
                recordings = page.items,
                filtered = filtered,
                cameras = cameras,
                filter = filter,
                refreshing = page.refreshing || page.initialLoading,
                hasMore = page.hasMore,
                loadingMore = page.loadingMore,
                loadMoreError = page.loadMoreError,
                facets = facets,
            )
        )
        if (!page.initialLoading && !page.refreshing) {
            pager.fillTo(filtered.size)
            refreshProcessing()
        }
    }

    private companion object {
        const val SEARCH_DEBOUNCE_MS = 400L

        /** The in-app filters (type and trigger) the server has no parameter for. */
        fun applyLocalFilters(recordings: List<Recording>, filter: RecordingsFilter): List<Recording> {
            var result = recordings
            if (filter.selectedModes.isNotEmpty()) {
                result = result.filter { r ->
                    val mode = when {
                        r.isSound() -> "Sound"
                        r.isContinuous() -> "Continuous"
                        r.isMotion() -> "Motion"
                        else -> "Object"
                    }
                    mode in filter.selectedModes
                }
            }
            if (filter.selectedTriggerTypes.isNotEmpty()) {
                result = result.filter { it.triggerType in filter.selectedTriggerTypes }
            }
            return result
        }
    }
}
