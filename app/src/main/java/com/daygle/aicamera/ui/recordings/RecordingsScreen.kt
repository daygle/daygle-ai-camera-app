package com.daygle.aicamera.ui.recordings

import com.daygle.aicamera.ui.library.FalsePositiveFilterChips
import androidx.compose.material.icons.filled.DoNotDisturbOn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.daygle.aicamera.data.model.Detection
import com.daygle.aicamera.data.model.FaceFacets
import com.daygle.aicamera.data.model.Recording
import com.daygle.aicamera.data.model.aiDescription
import com.daygle.aicamera.data.model.aiTags
import com.daygle.aicamera.data.model.faceIdentities
import com.daygle.aicamera.ui.LifecycleResumeEffect
import com.daygle.aicamera.ui.LocalUse24Hour
import com.daygle.aicamera.ui.components.AiDescriptionText
import com.daygle.aicamera.ui.components.EmptyState
import com.daygle.aicamera.ui.components.ErrorState
import com.daygle.aicamera.ui.components.InsightChips
import com.daygle.aicamera.ui.components.LoadingState
import com.daygle.aicamera.ui.events.cameraDisplayName
import com.daygle.aicamera.ui.events.dateRangeLabel
import com.daygle.aicamera.ui.formatDetectionSummary
import com.daygle.aicamera.ui.formatDuration
import com.daygle.aicamera.ui.formatEventLabel
import com.daygle.aicamera.ui.formatTimestamp
import com.daygle.aicamera.ui.isMotion
import com.daygle.aicamera.ui.isSound
import com.daygle.aicamera.ui.library.DateRangeFilterDialog
import com.daygle.aicamera.ui.library.FaceFilterChips
import com.daygle.aicamera.ui.library.FilterSection
import com.daygle.aicamera.ui.library.LoadMoreEffect
import com.daygle.aicamera.ui.library.PagingFooter
import com.daygle.aicamera.ui.library.RecordingSaveButton
import com.daygle.aicamera.ui.library.RecordingSaveMessages

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordingsScreen(
    onPlay: (Int) -> Unit,
    modifier: Modifier = Modifier,
    savedOnly: Boolean = false,
    viewModel: RecordingsViewModel = hiltViewModel(key = if (savedOnly) "saved-videos" else "recordings"),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val account by viewModel.recordingSave.account.collectAsStateWithLifecycle()
    val saving by viewModel.recordingSave.busy.collectAsStateWithLifecycle()
    RecordingSaveMessages(viewModel.recordingSave)
    LaunchedEffect(viewModel) { viewModel.open(savedOnly) }
    var showFilterSheet by remember(viewModel) { mutableStateOf(false) }
    LifecycleResumeEffect(onPause = viewModel::onScreenPaused, onResume = viewModel::onScreenResumed)

    if (showFilterSheet) {
        RecordingsFilterSheet(
            state = (state as? RecordingsUiState.Ready)?.data?.filter ?: RecordingsFilter(),
            availableModes = (state as? RecordingsUiState.Ready)?.data?.availableModes ?: emptyList(),
            availableCameras = (state as? RecordingsUiState.Ready)?.data?.availableCameras ?: emptyList(),
            availableTriggerTypes = (state as? RecordingsUiState.Ready)?.data?.availableTriggerTypes ?: emptyList(),
            availableObjectLabels = (state as? RecordingsUiState.Ready)?.data?.availableObjectLabels ?: emptyList(),
            availableSoundLabels = (state as? RecordingsUiState.Ready)?.data?.availableSoundLabels ?: emptyList(),
            availableAiTags = (state as? RecordingsUiState.Ready)?.data?.availableAiTags ?: emptyList(),
            faceFacets = (state as? RecordingsUiState.Ready)?.data?.faceFacets,
            cameraMap = (state as? RecordingsUiState.Ready)?.data?.cameras?.associate { it.id to it.displayName } ?: emptyMap(),
            onDismiss = { showFilterSheet = false },
            viewModel = viewModel
        )
    }

    when (val s = state) {
        RecordingsUiState.Loading -> LoadingState(modifier)
        is RecordingsUiState.Error -> ErrorState(s.message, onRetry = viewModel::load, modifier = modifier)
        is RecordingsUiState.Ready -> {
            val data = s.data
            val activeFilterCount = data.filter.activeCount()
            val cameraNames = remember(data.cameras) { data.cameras.associate { it.id to it.displayName } }
            
            Column(modifier) {
                // Modern Search & Filter Bar
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedTextField(
                            value = data.filter.query,
                            onValueChange = viewModel::setQuery,
                            modifier = Modifier.weight(1f),
                            placeholder = { Text("Search recordings, AI tags, faces…", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                            trailingIcon = {
                                if (data.filter.query.isNotBlank()) {
                                    IconButton(onClick = { viewModel.setQuery("") }) {
                                        Icon(Icons.Filled.Clear, contentDescription = "Clear search")
                                    }
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                            )
                        )
                        
                        BadgedBox(
                            badge = {
                                if (activeFilterCount > 0) {
                                    Badge { Text(activeFilterCount.toString()) }
                                }
                            }
                        ) {
                            IconButton(
                                onClick = { showFilterSheet = true },
                                modifier = Modifier
                                    .size(52.dp)
                                    .background(
                                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                                        RoundedCornerShape(16.dp)
                                    )
                            ) {
                                Icon(Icons.Filled.Tune, contentDescription = "Filter")
                            }
                        }
                    }
                }

                // Quick Chips Row
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Sort order quick view
                    AssistChip(
                        onClick = { showFilterSheet = true },
                        label = { Text(data.filter.sortOrder.label) },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.Sort, null, Modifier.size(18.dp)) },
                        shape = RoundedCornerShape(12.dp)
                    )

                    // Active modes (Sound/Object)
                    data.filter.selectedModes.forEach { mode ->
                        FilterChip(
                            selected = true,
                            onClick = { viewModel.toggleMode(mode) },
                            label = { Text(mode) },
                            shape = RoundedCornerShape(12.dp)
                        )
                    }

                    // Date range if active
                    if (data.filter.dateStart != null || data.filter.dateEnd != null) {
                        AssistChip(
                            onClick = { showFilterSheet = true },
                            label = { Text(dateRangeLabel(data.filter.dateStart, data.filter.dateEnd)) },
                            leadingIcon = { Icon(Icons.Filled.CalendarMonth, null, Modifier.size(18.dp)) },
                            trailingIcon = { 
                                Icon(
                                    Icons.Filled.Clear, 
                                    null, 
                                    Modifier.size(16.dp).clickable { viewModel.setDateRange(null, null) }
                                ) 
                            },
                            shape = RoundedCornerShape(12.dp)
                        )
                    }
                    
                    if (activeFilterCount > 0) {
                        TextButton(onClick = viewModel::clearFilters) {
                            Text("Reset", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                // List count status
                if (activeFilterCount > 0 && !data.refreshing) {
                    Text(
                        "${data.filtered.size}${if (data.hasMore) "+" else ""} matching recordings",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }

                // Recording list
                PullToRefreshBox(
                    isRefreshing = data.refreshing,
                    onRefresh = viewModel::load,
                    modifier = Modifier.weight(1f),
                ) {
                    if (data.filtered.isEmpty() && !data.hasMore && !data.loadingMore && data.loadMoreError == null) {
                        EmptyState(
                            when {
                                savedOnly && activeFilterCount == 0 -> "No saved videos yet. Save a clip to keep it here."
                                savedOnly -> "No saved videos match your filters."
                                activeFilterCount > 0 -> "No recordings match your filters."
                                else -> "No recordings on the server yet."
                            },
                        )
                    } else {
                        val lazyListState = rememberLazyListState(
                            initialFirstVisibleItemIndex = viewModel.scrollIndex
                        )
                        LaunchedEffect(lazyListState) {
                            snapshotFlow { lazyListState.firstVisibleItemIndex }
                                .collect { index -> viewModel.saveScrollIndex(index) }
                        }
                        LoadMoreEffect(lazyListState, hasMore = data.hasMore, onLoadMore = viewModel::loadMore)
                        LazyColumn(
                            state = lazyListState,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(data.filtered, key = { it.id }) { recording ->
                                RecordingRow(
                                    recording = recording,
                                    cameraNames = cameraNames,
                                    onPlay = { onPlay(recording.id) },
                                    saveEnabled = !saving,
                                    onSave = if (account?.isAdmin == true) {
                                        { viewModel.recordingSave.toggle(recording) }
                                    } else {
                                        null
                                    },
                                )
                            }
                            item(key = "paging-footer") {
                                PagingFooter(
                                    loadingMore = data.loadingMore,
                                    loadMoreError = data.loadMoreError,
                                    hasMore = data.hasMore,
                                    onLoadMore = viewModel::loadMore,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RecordingsFilterSheet(
    state: RecordingsFilter,
    availableModes: List<String>,
    availableCameras: List<String>,
    availableTriggerTypes: List<String>,
    availableObjectLabels: List<String>,
    availableSoundLabels: List<String>,
    availableAiTags: List<String>,
    faceFacets: FaceFacets?,
    cameraMap: Map<String, String>,
    onDismiss: () -> Unit,
    viewModel: RecordingsViewModel
) {
    var showDatePicker by remember { mutableStateOf(false) }

    if (showDatePicker) {
        DateRangeFilterDialog(
            start = state.dateStart,
            end = state.dateEnd,
            onApply = viewModel::setDateRange,
            onDismiss = { showDatePicker = false },
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        ),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Filters", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                TextButton(onClick = { viewModel.clearFilters(); onDismiss() }) {
                    Text("Clear All")
                }
            }

            // Sort By
            FilterSection(title = "Sort By", icon = Icons.AutoMirrored.Filled.Sort) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SortOrder.entries.forEach { sort ->
                        FilterChip(
                            selected = state.sortOrder == sort,
                            onClick = { viewModel.setSortOrder(sort) },
                            label = { Text(sort.label) },
                            shape = RoundedCornerShape(12.dp)
                        )
                    }
                }
            }

            // Hide what the server's AI check or a user marked as false
            // positives, or review only them before the server purges them.
            FilterSection(title = "False Positives", icon = Icons.Filled.DoNotDisturbOn) {
                FalsePositiveFilterChips(selected = state.falsePositive, onSelect = viewModel::setFalsePositive)
            }

            // Type (Object vs Sound)
            FilterSection(title = "Detection Type", icon = Icons.Filled.History) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    availableModes.forEach { mode ->
                        FilterChip(
                            selected = mode in state.selectedModes,
                            onClick = { viewModel.toggleMode(mode) },
                            label = { Text(mode) },
                            shape = RoundedCornerShape(12.dp)
                        )
                    }
                }
            }

            // Date Range
            FilterSection(title = "Time Period", icon = Icons.Filled.CalendarMonth) {
                AssistChip(
                    onClick = { showDatePicker = true },
                    label = { Text(dateRangeLabel(state.dateStart, state.dateEnd)) },
                    leadingIcon = { Icon(Icons.Filled.CalendarMonth, null, Modifier.size(18.dp)) },
                    shape = RoundedCornerShape(12.dp)
                )
            }

            // Trigger Types
            if (availableTriggerTypes.isNotEmpty()) {
                FilterSection(title = "Specific Trigger", icon = Icons.Filled.History) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        availableTriggerTypes.forEach { type ->
                            FilterChip(
                                selected = type in state.selectedTriggerTypes,
                                onClick = { viewModel.toggleTriggerType(type) },
                                label = { Text(formatEventLabel(type)) },
                                shape = RoundedCornerShape(12.dp)
                            )
                        }
                    }
                }
            }

            // Cameras
            if (availableCameras.isNotEmpty()) {
                FilterSection(title = "Cameras", icon = Icons.Filled.Videocam) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        availableCameras.forEach { cam ->
                            FilterChip(
                                selected = cam in state.selectedCameras,
                                onClick = { viewModel.toggleCamera(cam) },
                                label = { Text(cameraMap[cam] ?: formatEventLabel(cam)) },
                                shape = RoundedCornerShape(12.dp)
                            )
                        }
                    }
                }
            }

            // Labels
            if (availableObjectLabels.isNotEmpty()) {
                FilterSection(title = "Object Activity", icon = Icons.Filled.FilterList) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        availableObjectLabels.forEach { label ->
                            FilterChip(
                                selected = label in state.selectedLabels,
                                onClick = { viewModel.toggleLabel(label) },
                                label = { Text(formatEventLabel(label)) },
                                shape = RoundedCornerShape(12.dp)
                            )
                        }
                    }
                }
            }

            if (availableSoundLabels.isNotEmpty()) {
                FilterSection(title = "Sound Activity", icon = Icons.Filled.GraphicEq) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        availableSoundLabels.forEach { label ->
                            FilterChip(
                                selected = label in state.selectedLabels,
                                onClick = { viewModel.toggleLabel(label) },
                                label = { Text(formatEventLabel(label)) },
                                shape = RoundedCornerShape(12.dp)
                            )
                        }
                    }
                }
            }

            if (faceFacets != null && (faceFacets.people.isNotEmpty() || faceFacets.unknown > 0)) {
                FilterSection(title = "Faces", icon = Icons.Filled.Face) {
                    FaceFilterChips(faces = faceFacets, selected = state.face, onSelect = viewModel::setFace)
                }
            }

            if (availableAiTags.isNotEmpty()) {
                FilterSection(title = "AI Tags", icon = Icons.Filled.AutoAwesome) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        availableAiTags.forEach { tag ->
                            FilterChip(
                                selected = tag in state.selectedLabels,
                                onClick = { viewModel.toggleLabel(tag) },
                                label = { Text(formatEventLabel(tag)) },
                                shape = RoundedCornerShape(12.dp)
                            )
                        }
                    }
                }
            }

            Button(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp)
            ) {
                Text("Show Results")
            }
        }
    }
}

@Composable
private fun RecordingRow(
    recording: Recording,
    cameraNames: Map<String, String>,
    onPlay: () -> Unit,
    saveEnabled: Boolean,
    onSave: (() -> Unit)?,
) {
    // Row content is derived purely from the recording; compute it once rather
    // than on every recomposition while the list scrolls.
    val isSound = remember(recording) { recording.isSound() }
    val isMotion = remember(recording) { recording.isMotion() }
    val detectionsToShow = remember(recording) { recording.combinedDetections() }
    val aiTags = remember(recording) { recording.aiTags() }
    val faces = remember(recording) { recording.faceIdentities() }
    val description = remember(recording) { recording.aiDescription() }
    val cameraName = remember(recording, cameraNames) { recording.cameraDisplayName(cameraNames) }
    Card(
        onClick = onPlay,
        enabled = recording.mediaReady,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        ListItem(
            content = {
                Text(
                    recording.title(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            supportingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = when {
                                isSound -> Icons.Filled.GraphicEq
                                isMotion -> Icons.AutoMirrored.Filled.DirectionsRun
                                else -> Icons.Filled.Videocam
                            },
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f)
                        )
                        Text(
                            listOfNotNull(cameraName, recording.subtitle(LocalUse24Hour.current))
                                .joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (detectionsToShow.isNotEmpty()) {
                        Text(
                            formatDetectionSummary(detectionsToShow),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    InsightChips(
                        aiTags = aiTags,
                        faces = faces,
                        maxTags = 4,
                        falsePositive = recording.falsePositive,
                        shownDetections = detectionsToShow,
                    )
                    if (recording.isSaved == true) {
                        Text("Saved", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    AiDescriptionText(description?.text)
                }
            },
            leadingContent = {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            when {
                                isSound -> MaterialTheme.colorScheme.tertiaryContainer
                                isMotion -> MaterialTheme.colorScheme.secondaryContainer
                                else -> MaterialTheme.colorScheme.primaryContainer
                            }
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = when {
                            !recording.mediaReady -> Icons.Filled.Videocam
                            isSound -> Icons.Filled.GraphicEq
                            isMotion -> Icons.AutoMirrored.Filled.DirectionsRun
                            // A type icon, not a second play control (the
                            // play button is on the right).
                            else -> Icons.Filled.Videocam
                        },
                        contentDescription = null,
                        tint = if (recording.mediaReady) {
                            when {
                                isSound -> MaterialTheme.colorScheme.onTertiaryContainer
                                isMotion -> MaterialTheme.colorScheme.onSecondaryContainer
                                else -> MaterialTheme.colorScheme.onPrimaryContainer
                            }
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
                        },
                        modifier = Modifier.size(28.dp),
                    )
                }
            },
            trailingContent = {
                Box(
                    modifier = Modifier.fillMaxHeight(),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                if (recording.mediaReady) formatDuration(recording.durationSeconds) else "Processing",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        if (onSave != null) {
                            RecordingSaveButton(recording, enabled = saveEnabled, onClick = onSave)
                        }
                        if (recording.mediaReady) {
                            IconButton(
                                onClick = onPlay,
                                modifier = Modifier
                                    .size(40.dp)
                                    .background(MaterialTheme.colorScheme.primaryContainer, CircleShape)
                            ) {
                                Icon(
                                    Icons.Filled.PlayArrow,
                                    contentDescription = "Play Recording",
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent)
        )
    }
}

/**
 * A recording can span several events, so combine detections from the clip and
 * its events into one list, deduplicated by label (keeping the most confident).
 */
private fun Recording.combinedDetections(): List<Detection> {
    val eventDetections = events.flatMap { it.detections }
    val confidenceDetections = labelConfidences.map { (label, confidence) -> Detection(label, confidence) }
    return (detections + eventDetections + confidenceDetections)
        .filter { it.label.isNotBlank() }
        .groupBy { it.label.lowercase() }
        .map { (_, grouped) ->
            // Keep the most confident entry, carrying over the motion share
            // when only another copy recorded it.
            val best = grouped.maxBy { it.confidence }
            best.copy(motionFraction = best.motionFraction ?: grouped.mapNotNull { it.motionFraction }.maxOrNull())
        }
        .sortedByDescending { it.confidence }
}

private fun Recording.title(): String {
    return formatEventLabel(topLabel ?: "Recording")
}

/**
 * Display name of the clip's camera: the configured name, else the name stored
 * on its triggering event, else the prettified camera id.
 */
private fun Recording.cameraDisplayName(cameraNames: Map<String, String>): String? {
    val id = cameraId?.takeIf { it.isNotBlank() }
    return id?.let { cameraNames[it] }?.takeIf { it.isNotBlank() }
        ?: (event ?: events.firstOrNull())?.cameraDisplayName(cameraNames)
        ?: id?.let(::formatEventLabel)
}

private fun Recording.subtitle(use24Hour: Boolean): String {
    return formatTimestamp(startedAt, use24Hour)
}
