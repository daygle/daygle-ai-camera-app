package com.daygle.aicamera.ui.timeline

import com.daygle.aicamera.data.model.Event
import com.daygle.aicamera.data.model.GROUP_FILTER_PREFIX
import com.daygle.aicamera.data.model.GroupFacet
import com.daygle.aicamera.data.model.Recording
import com.daygle.aicamera.data.model.TimelineSegmentDto
import com.daygle.aicamera.data.model.aiDescription
import com.daygle.aicamera.data.model.isObjectLabel
import com.daygle.aicamera.data.model.isSoundLabel
import java.util.Locale

/** What a clip was found to show or sound like, in lower case. */
internal data class ClipContents(val labels: Set<String>, val aiTags: Set<String>)

internal fun TimelineSegmentDto.contents(): ClipContents = clipContents(labels, triggerLabel, aiLabels, listOf(event) + events)

internal fun Recording.contents(): ClipContents = clipContents(labels, triggerLabel, aiLabels, listOf(event) + events)

/** Tags come from the linked events too: [aiLabels] leaves out one that names an object the detector also found. */
private fun clipContents(labels: List<String>, triggerLabel: String?, aiLabels: List<String>, events: List<Event?>) = ClipContents(
    labels = (labels + listOfNotNull(triggerLabel)).normalized(),
    aiTags = (aiLabels + events.flatMap { it?.aiDescription()?.tags.orEmpty() }).normalized(),
)

private fun List<String>.normalized(): Set<String> =
    mapNotNullTo(linkedSetOf()) { value -> value.trim().lowercase(Locale.ROOT).takeIf { it.isNotEmpty() } }

/**
 * The Timeline's object filter. The day is already loaded, so it applies in
 * the app, by the same rules as the web Timeline.
 */
data class TimelineFilter(
    /** An object, a sound, or a whole group ([GroupFacet.filterValue]). */
    val label: String? = null,
    /** What the AI model named; combines with [label]. */
    val aiTag: String? = null,
) {
    val isActive: Boolean get() = label != null || aiTag != null

    /** The chosen group's name, or null when [label] is a single object or sound. */
    val group: String? get() = label?.takeIf { it.startsWith(GROUP_FILTER_PREFIX) }?.removePrefix(GROUP_FILTER_PREFIX)

    internal fun matches(clip: ClipContents, groups: Map<String, List<String>>): Boolean {
        if (aiTag != null && aiTag !in clip.aiTags) return false
        val name = group ?: return label == null || label in clip.labels
        return clip.isIn(groups[name].orEmpty())
    }
}

private fun ClipContents.isIn(members: List<String>): Boolean = members.normalized().any { it in labels }

/** What can be picked: whatever the day's clips hold. */
data class TimelineOptions(
    val groups: List<GroupFacet> = emptyList(),
    val objects: List<String> = emptyList(),
    val sounds: List<String> = emptyList(),
    val aiTags: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = groups.isEmpty() && objects.isEmpty() && sounds.isEmpty() && aiTags.isEmpty()
}

/** A choice in [filter] stays listed on a day without it, so it can be seen and cleared. */
internal fun timelineOptions(
    clips: Collection<ClipContents>,
    groups: Map<String, List<String>>,
    filter: TimelineFilter,
): TimelineOptions {
    val single = filter.label.takeIf { filter.group == null }
    val labels = (clips.flatMap { it.labels } + listOfNotNull(single)).distinct().sorted()
    return TimelineOptions(
        groups = groups.keys.sorted()
            .map { name -> GroupFacet(name, clips.count { it.isIn(groups[name].orEmpty()) }) }
            .plus(listOfNotNull(filter.group?.takeIf { it !in groups }?.let { GroupFacet(it) }))
            .filter { it.count > 0 || it.value == filter.group },
        objects = labels.filter(::isObjectLabel),
        sounds = labels.filter(::isSoundLabel),
        aiTags = (clips.flatMap { it.aiTags } + listOfNotNull(filter.aiTag)).distinct().sorted(),
    )
}
