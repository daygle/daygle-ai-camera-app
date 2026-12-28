package com.daygle.aicamera.ui.library

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Category
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.daygle.aicamera.data.model.FaceFacets
import com.daygle.aicamera.data.model.FalsePositiveFilter
import com.daygle.aicamera.data.model.GroupFacet
import com.daygle.aicamera.ui.datePickerDate
import com.daygle.aicamera.ui.datePickerMillis
import com.daygle.aicamera.ui.formatEventLabel
import java.time.LocalDate

/**
 * Asks for the next page when the list is scrolled within [threshold] rows of
 * its end. [onLoadMore] is expected to ignore calls while a page is loading.
 */
@Composable
fun LoadMoreEffect(
    listState: LazyListState,
    hasMore: Boolean,
    threshold: Int = 8,
    onLoadMore: () -> Unit,
) {
    val currentOnLoadMore by rememberUpdatedState(onLoadMore)
    val nearEnd by remember(listState, threshold) {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: return@derivedStateOf false
            info.totalItemsCount > 0 && last >= info.totalItemsCount - 1 - threshold
        }
    }
    // Keyed on both, so a short list that never scrolls still asks again when
    // another page becomes available (e.g. after a filter change).
    LaunchedEffect(hasMore, nearEnd) {
        if (hasMore && nearEnd) currentOnLoadMore()
    }
}

/** Last row of a paged list: a spinner while loading, or a retry after a failure. */
@Composable
fun PagingFooter(
    loadingMore: Boolean,
    loadMoreError: String?,
    hasMore: Boolean,
    onLoadMore: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        when {
            loadingMore -> CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
            loadMoreError != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    loadMoreError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                TextButton(onClick = onLoadMore) { Text("Retry") }
            }
            hasMore -> TextButton(onClick = onLoadMore) { Text("Load More") }
        }
    }
}

/**
 * Section header (icon + title) used by every library filter bottom sheet
 * (Events, Recordings, Snapshots).
 */
@Composable
internal fun FilterSection(
    title: String,
    icon: ImageVector,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        content()
    }
}

/** The horizontally scrolling row every group of filter chips sits in. */
@Composable
internal fun ChipRow(content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

/** One chip in a library filter sheet. */
@Composable
internal fun LibraryFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    leadingIcon: ImageVector? = null,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = leadingIcon?.let { { Icon(it, null, Modifier.size(18.dp)) } },
        shape = RoundedCornerShape(12.dp),
    )
}

/** A [ChipRow] with one chip per option, for the common case of a plain list. */
@Composable
internal fun <T> FilterChips(
    options: Iterable<T>,
    isSelected: (T) -> Boolean,
    onClick: (T) -> Unit,
    label: (T) -> String,
) {
    ChipRow {
        options.forEach { option ->
            LibraryFilterChip(label = label(option), selected = isSelected(option), onClick = { onClick(option) })
        }
    }
}

/**
 * The False Positives filter (single choice): hide them, or list only them.
 * Tapping the selected chip clears it. Servers without false-positive
 * support ignore the parameter, so the list is unchanged there.
 */
@Composable
internal fun FalsePositiveFilterChips(
    selected: FalsePositiveFilter?,
    onSelect: (FalsePositiveFilter?) -> Unit,
) {
    FilterChips(
        options = FalsePositiveFilter.entries,
        isSelected = { it == selected },
        onClick = { onSelect(it.takeIf { option -> option != selected }) },
        label = { it.label },
    )
}

/**
 * The Object Groups section: one chip per group, which lists every object in
 * it. A group shares the single label choice with the object and sound chips.
 * Hidden when the window holds none, or the server can't filter by group.
 */
@Composable
internal fun GroupFilterSection(
    groups: List<GroupFacet>,
    selectedLabels: Set<String>,
    onToggle: (String) -> Unit,
) {
    if (groups.isEmpty()) return
    FilterSection(title = "Object Groups", icon = Icons.Filled.Category) {
        FilterChips(
            options = groups,
            isSelected = { it.filterValue in selectedLabels },
            onClick = { onToggle(it.filterValue) },
            label = { formatEventLabel(it.value) },
        )
    }
}

/** The AI Tags section (single choice): what the AI model named, apart from what was detected. */
@Composable
internal fun AiTagFilterSection(
    tags: List<String>,
    selected: String?,
    onToggle: (String) -> Unit,
) {
    if (tags.isEmpty()) return
    FilterSection(title = "AI Tags", icon = Icons.Filled.AutoAwesome) {
        FilterChips(
            options = tags,
            isSelected = { it == selected },
            onClick = onToggle,
            label = ::formatEventLabel,
        )
    }
}

/**
 * Face filter chips (single choice): any face, unrecognised faces, or one
 * recognised person, from the server's facets for the current window.
 */
@Composable
fun FaceFilterChips(
    faces: FaceFacets,
    selected: String?,
    onSelect: (String?) -> Unit,
) {
    val options = buildList {
        add("any" to "Any Face")
        if (faces.unknown > 0) add("unknown" to "Unknown (${faces.unknown})")
        faces.people.forEach { add(it.value to "${it.name} (${it.count})") }
    }
    FilterChips(
        options = options,
        isSelected = { (value, _) -> value == selected },
        onClick = { (value, _) -> onSelect(value.takeIf { it != selected }) },
        label = { (_, label) -> label },
    )
}

/**
 * The date-range picker every library filter sheet opens (Events, Recordings
 * and Snapshots), remembering the sheet's current window as the initial
 * selection. Applying yields the picked local dates (null = unbounded).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateRangeFilterDialog(
    start: LocalDate?,
    end: LocalDate?,
    onApply: (LocalDate?, LocalDate?) -> Unit,
    onDismiss: () -> Unit,
) {
    val pickerState = rememberDateRangePickerState(
        initialSelectedStartDateMillis = datePickerMillis(start),
        initialSelectedEndDateMillis = datePickerMillis(end),
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                onApply(
                    datePickerDate(pickerState.selectedStartDateMillis),
                    datePickerDate(pickerState.selectedEndDateMillis),
                )
                onDismiss()
            }) {
                Text("Apply")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    ) {
        DateRangePicker(state = pickerState)
    }
}
