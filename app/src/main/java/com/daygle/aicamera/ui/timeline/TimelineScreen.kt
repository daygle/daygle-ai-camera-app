package com.daygle.aicamera.ui.timeline

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsRun
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.daygle.aicamera.ui.LocalUse24Hour
import com.daygle.aicamera.ui.components.EmptyState
import com.daygle.aicamera.ui.components.ErrorState
import com.daygle.aicamera.ui.components.LoadingState
import com.daygle.aicamera.ui.components.labelColorsOn
import com.daygle.aicamera.ui.datePickerDate
import com.daygle.aicamera.ui.datePickerMillis
import com.daygle.aicamera.ui.formatEventLabel
import com.daygle.aicamera.ui.library.AiTagFilterSection
import com.daygle.aicamera.ui.library.FilterChips
import com.daygle.aicamera.ui.library.FilterSection
import com.daygle.aicamera.ui.library.GroupFilterSection
import com.daygle.aicamera.ui.timeFormatter
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

private const val DEFAULT_MINUTE_WIDTH = 4f
private const val MIN_MINUTE_WIDTH = 1f

/** How far before the day's first activity the lanes open. */
private const val LEAD_IN_MINUTES = 30f
private const val MAX_MINUTE_WIDTH = 40f
private const val TOTAL_MINUTES = 24 * 60

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimelineScreen(
    onOpenRecording: (Int) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: TimelineViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var showDatePicker by remember { mutableStateOf(false) }
    var showTimePicker by remember { mutableStateOf<String?>(null) } // "start" or "end"
    var showFilterSheet by remember { mutableStateOf(false) }
    var minuteWidth by remember { mutableFloatStateOf(DEFAULT_MINUTE_WIDTH) }

    if (showFilterSheet) {
        (state as? TimelineUiState.Ready)?.data?.let { data ->
            TimelineFilterSheet(
                filter = data.filter,
                options = data.options,
                onToggleLabel = viewModel::toggleLabel,
                onToggleAiTag = viewModel::toggleAiTag,
                onClear = viewModel::clearFilter,
                onDismiss = { showFilterSheet = false },
            )
        }
    }

    if (showDatePicker) {
        val dateState = rememberDatePickerState(
            initialSelectedDateMillis = datePickerMillis((state as? TimelineUiState.Ready)?.data?.date)
                ?: datePickerMillis(LocalDate.now())
                ?: System.currentTimeMillis()
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    datePickerDate(dateState.selectedDateMillis)?.let(viewModel::setDate)
                    showDatePicker = false
                }) { Text("Apply") }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) { Text("Cancel") }
            },
        ) {
            DatePicker(
                state = dateState,
                title = {
                    Text(
                        "Select Date",
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            )
        }
    }

    if (showTimePicker != null) {
        val initialTime = if (showTimePicker == "start") {
            (state as? TimelineUiState.Ready)?.data?.startTime ?: LocalTime.MIN
        } else {
            (state as? TimelineUiState.Ready)?.data?.endTime ?: LocalTime.MAX
        }
        
        val timePickerState = rememberTimePickerState(
            initialHour = initialTime.hour,
            initialMinute = initialTime.minute,
            is24Hour = LocalUse24Hour.current
        )

        AlertDialog(
            onDismissRequest = { showTimePicker = null },
            confirmButton = {
                TextButton(onClick = {
                    val newTime = LocalTime.of(timePickerState.hour, timePickerState.minute)
                    val current = (state as? TimelineUiState.Ready)?.data
                    if (current != null) {
                        if (showTimePicker == "start") {
                            viewModel.setTimeRange(newTime, current.endTime)
                        } else {
                            viewModel.setTimeRange(current.startTime, newTime)
                        }
                    }
                    showTimePicker = null
                }) { Text("OK") }
            },
            dismissButton = {
                TextButton(onClick = { showTimePicker = null }) { Text("Cancel") }
            },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (showTimePicker == "start") "Set Start Time" else "Set End Time", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(16.dp))
                    TimePicker(state = timePickerState)
                }
            }
        )
    }

    when (val s = state) {
        TimelineUiState.Loading -> LoadingState(modifier)
        is TimelineUiState.Error -> ErrorState(s.message, onRetry = viewModel::load, modifier = modifier)
        is TimelineUiState.Ready -> {
            val data = s.data
            val locale = LocalLocale.current.platformLocale
            
            Column(modifier.fillMaxSize()) {
                // Header
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Activity Timeline", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            Text(
                                data.date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale)),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val timeFmt = timeFormatter(LocalUse24Hour.current, locale)
                                Surface(
                                    onClick = { showTimePicker = "start" },
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        data.startTime.format(timeFmt),
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Text(" - ", style = MaterialTheme.typography.bodySmall)
                                Surface(
                                    onClick = { showTimePicker = "end" },
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        data.endTime.format(timeFmt),
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                if (data.startTime != LocalTime.MIN || data.endTime != LocalTime.MAX) {
                                    TextButton(
                                        onClick = { viewModel.setTimeRange(LocalTime.MIN, LocalTime.MAX) },
                                        contentPadding = PaddingValues(0.dp),
                                        modifier = Modifier.height(32.dp)
                                    ) {
                                        Text("Reset", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            FilterChip(
                                selected = data.alertOnly,
                                onClick = { viewModel.setAlertOnly(!data.alertOnly) },
                                label = { Text("Alert Only") },
                                leadingIcon = {
                                    Icon(Icons.Filled.NotificationsActive, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                            )
                            IconButton(onClick = { showDatePicker = true }) {
                                Icon(Icons.Filled.CalendarMonth, contentDescription = "Change Date")
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = data.filter.isActive,
                        onClick = { showFilterSheet = true },
                        label = { Text(filterName(data.filter) ?: "All Objects") },
                        leadingIcon = { Icon(Icons.Filled.Tune, contentDescription = "Filter", modifier = Modifier.size(18.dp)) },
                    )
                    if (data.cameras.size > 1) {
                        FilterChip(
                            selected = data.cameraId == null,
                            onClick = { viewModel.setCamera(null) },
                            label = { Text("All Cameras") },
                        )
                        data.cameras.forEach { camera ->
                            FilterChip(
                                selected = data.cameraId == camera.id,
                                onClick = { viewModel.setCamera(camera.id) },
                                label = { Text(camera.name?.takeIf { it.isNotBlank() } ?: camera.id) },
                            )
                        }
                    }
                }

                PullToRefreshBox(
                    isRefreshing = data.refreshing,
                    onRefresh = viewModel::load,
                    modifier = Modifier.weight(1f)
                ) {
                    val hasSegments = data.allSegments.isNotEmpty()

                    // One scroll position for all lanes, so a time lines up
                    // across them. A new day opens at its first activity
                    // rather than at midnight.
                    val laneScroll = rememberScrollState()
                    val density = LocalDensity.current
                    val firstMinute = data.allSegments.minOfOrNull { it.startMinute }
                    // Scroll once per day, after that day's rows have arrived:
                    // while refreshing, the previous day's rows are still shown,
                    // and a filter toggle or refresh must not move the user.
                    var scrolledForDate by rememberSaveable { mutableStateOf<LocalDate?>(null) }
                    LaunchedEffect(data.date, data.refreshing, firstMinute) {
                        if (!data.refreshing && firstMinute != null && scrolledForDate != data.date) {
                            val minute = (firstMinute - LEAD_IN_MINUTES).coerceAtLeast(0f)
                            laneScroll.scrollTo(with(density) { (minute * minuteWidth).dp.roundToPx() })
                            scrolledForDate = data.date
                        }
                    }

                    // Someone who picks "Cat" wants to see the cat: when no
                    // match is in view, move to the first one.
                    var shownFilter by rememberSaveable { mutableStateOf(filterName(data.filter)) }
                    LaunchedEffect(data.filter, data.refreshing) {
                        val chosen = filterName(data.filter)
                        if (data.refreshing || chosen == shownFilter) return@LaunchedEffect
                        shownFilter = chosen
                        val pixelsPerMinute = with(density) { minuteWidth.dp.toPx() }
                        val from = laneScroll.value / pixelsPerMinute
                        val target = scrollMinute(data.allSegments, from, from + laneScroll.viewportSize / pixelsPerMinute)
                        if (chosen != null && target != null) laneScroll.animateScrollTo((target * pixelsPerMinute).toInt())
                    }

                    if (!hasSegments) {
                        EmptyState(
                            emptyMessage(data) + "${data.date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))}.",
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        val barColors = labelColorsOn(MaterialTheme.colorScheme.background)
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(vertical = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(32.dp)
                        ) {
                            TimelineLane(
                                title = "Object Detections",
                                icon = Icons.Filled.Videocam,
                                segments = data.objectSegments,
                                color = MaterialTheme.colorScheme.primary,
                                labelColors = barColors,
                                locale = locale,
                                scrollState = laneScroll,
                                minuteWidth = minuteWidth,
                                onMinuteWidthChange = { minuteWidth = it.coerceIn(MIN_MINUTE_WIDTH, MAX_MINUTE_WIDTH) },
                                onSegmentClick = onOpenRecording
                            )

                            TimelineLane(
                                title = "Sound Detections",
                                icon = Icons.Filled.GraphicEq,
                                segments = data.soundSegments,
                                color = MaterialTheme.colorScheme.tertiary,
                                labelColors = barColors,
                                locale = locale,
                                scrollState = laneScroll,
                                minuteWidth = minuteWidth,
                                onMinuteWidthChange = { minuteWidth = it.coerceIn(MIN_MINUTE_WIDTH, MAX_MINUTE_WIDTH) },
                                onSegmentClick = onOpenRecording
                            )

                            TimelineLane(
                                title = "Motion Recordings",
                                icon = Icons.AutoMirrored.Filled.DirectionsRun,
                                segments = data.motionSegments,
                                color = MaterialTheme.colorScheme.secondary,
                                labelColors = barColors,
                                locale = locale,
                                scrollState = laneScroll,
                                minuteWidth = minuteWidth,
                                onMinuteWidthChange = { minuteWidth = it.coerceIn(MIN_MINUTE_WIDTH, MAX_MINUTE_WIDTH) },
                                onSegmentClick = onOpenRecording
                            )

                            if (data.continuousSegments.isNotEmpty()) {
                                TimelineLane(
                                    title = "Continuous Recording",
                                    icon = Icons.Filled.Videocam,
                                    segments = data.continuousSegments,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    locale = locale,
                                    scrollState = laneScroll,
                                    minuteWidth = minuteWidth,
                                    onMinuteWidthChange = { minuteWidth = it.coerceIn(MIN_MINUTE_WIDTH, MAX_MINUTE_WIDTH) },
                                    onSegmentClick = onOpenRecording
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The filter in words ("Cat", "Cat + Ladder"), or null when everything is shown. */
private fun filterName(filter: TimelineFilter): String? =
    listOfNotNull(filter.group ?: filter.label, filter.aiTag).map(::formatEventLabel)
        .takeIf { it.isNotEmpty() }?.joinToString(" + ")

private fun emptyMessage(data: TimelineReady): String {
    val filtered = filterName(data.filter)
    return when {
        filtered != null && data.alertOnly -> "No $filtered alerts on "
        filtered != null -> "No $filtered clips on "
        data.alertOnly -> "No alerts on "
        else -> "No activity on "
    }
}

/** Where to scroll so a clip is in view; null when one already is, or there are none. */
internal fun scrollMinute(segments: List<TimelineSegment>, fromMinute: Float, toMinute: Float): Float? {
    if (segments.any { it.startMinute < toMinute && it.startMinute + it.durationMinutes > fromMinute }) return null
    return segments.minOfOrNull { it.startMinute }?.let { (it - LEAD_IN_MINUTES).coerceAtLeast(0f) }
}

/** What to show on the lanes: one group, object or sound, and one AI tag. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimelineFilterSheet(
    filter: TimelineFilter,
    options: TimelineOptions,
    onToggleLabel: (String) -> Unit,
    onToggleAiTag: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val selected = setOfNotNull(filter.label)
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
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Filters", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                TextButton(onClick = { onClear(); onDismiss() }) { Text("Clear All") }
            }

            if (options.isEmpty) {
                Text("Nothing was detected on this day.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            GroupFilterSection(options.groups, selected, onToggleLabel)
            if (options.objects.isNotEmpty()) {
                FilterSection(title = "Object Activity", icon = Icons.Filled.FilterList) {
                    FilterChips(options.objects, { it in selected }, onToggleLabel, ::formatEventLabel)
                }
            }
            if (options.sounds.isNotEmpty()) {
                FilterSection(title = "Sound Activity", icon = Icons.Filled.GraphicEq) {
                    FilterChips(options.sounds, { it in selected }, onToggleLabel, ::formatEventLabel)
                }
            }
            AiTagFilterSection(options.aiTags, filter.aiTag, onToggleAiTag)

            Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Text("Show Results")
            }
        }
    }
}

@Composable
private fun TimelineLane(
    title: String,
    icon: ImageVector,
    segments: List<TimelineSegment>,
    color: Color,
    locale: Locale,
    scrollState: ScrollState,
    minuteWidth: Float,
    onMinuteWidthChange: (Float) -> Unit,
    onSegmentClick: (Int) -> Unit,
    /** The bars whose [TimelineSegment.label] is in here have that colour instead of [color]. */
    labelColors: Map<String, Color> = emptyMap(),
) {
    // The gesture detector below is installed once; read the latest width and
    // callback through State so each pinch builds on the current zoom instead
    // of restarting from the width the lane was first composed with.
    val currentMinuteWidth by rememberUpdatedState(minuteWidth)
    val currentOnMinuteWidthChange by rememberUpdatedState(onMinuteWidthChange)
    val currentOnSegmentClick by rememberUpdatedState(onSegmentClick)
    val use24Hour = LocalUse24Hour.current

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(icon, null, modifier = Modifier.size(20.dp), tint = color)
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(140.dp)
                .horizontalScroll(scrollState)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
                .pointerInput(Unit) {
                    awaitEachGesture {
                        // Wait for a second finger before claiming the gesture,
                        // so single-finger drags stay with horizontalScroll.
                        awaitFirstDown(requireUnconsumed = false)
                        var zooming = false
                        do {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.count { it.pressed }
                            if (pressed >= 2) {
                                val zoom = event.calculateZoom()
                                if (zoom != 1f) {
                                    currentOnMinuteWidthChange(currentMinuteWidth * zoom)
                                }
                                // Consume only multi-touch moves so the scroll
                                // container does not pan while pinching.
                                event.changes.forEach { change ->
                                    if (change.pressed && change.positionChanged()) change.consume()
                                }
                                zooming = true
                            } else if (zooming) {
                                // One finger lifted: keep the remaining finger
                                // from turning the pinch into a scroll jump.
                                event.changes.forEach { change ->
                                    if (change.pressed) change.consume()
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }
        ) {
            // Scaled with the font size and themed, unlike a fixed-pixel grey.
            val labelColor = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
            val labelSizePx = with(LocalDensity.current) { 11.sp.toPx() }
            val textPaint = remember(labelColor, labelSizePx) {
                android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = labelColor
                    this.textSize = labelSizePx
                    this.textAlign = android.graphics.Paint.Align.LEFT
                }
            }

            Canvas(
                modifier = Modifier
                    .fillMaxHeight()
                    .width((TOTAL_MINUTES * minuteWidth).dp)
                    .pointerInput(segments) {
                        detectTapGestures { offset ->
                            // minuteWidth is in dp; pointer offsets are pixels.
                            val minute = offset.x / currentMinuteWidth.dp.toPx()
                            // Bars of several cameras can overlap: open the one drawn on top.
                            val segment = segments.findLast {
                                minute >= it.startMinute && minute <= (it.startMinute + it.durationMinutes)
                            }
                            segment?.let { currentOnSegmentClick(it.recordingId) }
                        }
                    }
            ) {
                // minuteWidth is a dp width, while DrawScope works in pixels.
                val pxPerMinute = minuteWidth.dp.toPx()
                // Draw hour markers
                for (hour in 0..24) {
                    val x = hour * 60 * pxPerMinute
                    drawLine(
                        color = Color.Gray.copy(alpha = 0.4f),
                        start = Offset(x, 0f),
                        end = Offset(x, size.height),
                        strokeWidth = 1.dp.toPx()
                    )
                    
                    if (hour < 24) {
                        // Label sits just right of its own gridline, so a bar
                        // starting on the line reads as that hour.
                        drawIntoCanvas { canvas ->
                            canvas.nativeCanvas.drawText(
                                LocalTime.of(hour, 0).format(timeFormatter(use24Hour, locale)),
                                x + 4.dp.toPx(),
                                size.height - 8.dp.toPx(),
                                textPaint
                            )
                        }
                    }
                }

                // Draw segments
                segments.forEach { segment ->
                    val x = segment.startMinute * pxPerMinute
                    val width = segment.durationMinutes * pxPerMinute
                    
                    drawRoundRect(
                        color = segment.label?.let(labelColors::get) ?: color,
                        topLeft = Offset(x, 20.dp.toPx()),
                        size = Size(width.coerceAtLeast(4f), 80.dp.toPx()),
                        cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                    )
                }
            }
        }
    }
}
