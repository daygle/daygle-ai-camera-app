package com.daygle.aicamera.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The server-side filters shared by the Events, Snapshots and Recordings
 * lists, mirroring the web UI's library filter bar. Null or blank fields are
 * not sent. Timestamps are ISO-8601 with an offset.
 */
data class LibraryQuery(
    val query: String? = null,
    val since: String? = null,
    val until: String? = null,
    val cameraId: String? = null,
    val label: String? = null,
    /** Recordings only: match [label] against detections alone, not AI tags too (`label_source`). */
    val detectedOnly: Boolean = false,
    /** What the AI model named, whatever the detector called it (`ai_tag`). */
    val aiTag: String? = null,
    /** `any`, `unknown`, `id:<person_id>` or `name:<name>`. */
    val face: String? = null,
    val alertedOnly: Boolean = false,
    val oldestFirst: Boolean = false,
    /** Events only: the AI verification verdict to match (`ai_check`). */
    val aiCheck: AiVerdict? = null,
    /** Hide false positives, or list only them (`false_positive`); null = all. */
    val falsePositive: FalsePositiveFilter? = null,
    /**
     * Events only: the AI's per-detection verdict to match. Sent as the same
     * `ai_check` parameter as [aiCheck], so only one of the two is set.
     */
    val objectCheck: DetectionVerdictFilter? = null,
) {
    val sort: String get() = if (oldestFirst) "oldest" else "newest"
    val q: String? get() = query?.trim()?.takeIf { it.isNotEmpty() }
}

/**
 * Whether the server filters AI tags apart from detected objects. A failed
 * [facets] request (null) says nothing about a server that has [known] answered.
 */
fun serverFiltersTagsApart(known: Boolean?, facets: LibraryFacets?): Boolean =
    facets?.let { it.aiTags != null } ?: known ?: false

/**
 * The query as the server takes it: an older one ([tagsApart] false) has no
 * parameter for a tag and takes it as the label. Until it has answered (null)
 * it is taken for a current one; an older server ignores what it does not know.
 */
fun LibraryQuery.forServer(tagsApart: Boolean?): LibraryQuery =
    if (tagsApart == false) copy(label = aiTag ?: label, aiTag = null) else copy(detectedOnly = true)

/** The Events AI Check filter's per-detection options (the server's `ai_check`). */
enum class DetectionVerdictFilter(val queryValue: String, val label: String) {
    CONFIRMED("object_confirmed", "AI Confirmed Object"),
    REJECTED("object_rejected", "AI Rejected Object"),
}

/** The library lists' False Positives filter (the server's `false_positive` parameter). */
enum class FalsePositiveFilter(val queryValue: String, val label: String) {
    HIDE("hide", "Hide False Positives"),
    ONLY("only", "Only False Positives"),
}

/** `GET /api/library/facets`: Label, object group, AI tag and Face options for the selected time window. */
@Serializable
data class LibraryFacets(
    val labels: List<LabelFacet> = emptyList(),
    /** Object groups with something in the window; empty on servers that can't filter by group. */
    val groups: List<GroupFacet> = emptyList(),
    /**
     * AI tags, which filter apart from [labels]. Null on older servers, which
     * take a tag as the label instead (and on recordings list it there).
     */
    @SerialName("ai_tags") val aiTags: List<AiTagFacet>? = null,
    val faces: FaceFacets = FaceFacets(),
)

/** Marks a label choice as one of the server's object groups. */
const val GROUP_FILTER_PREFIX = "group:"

/** One of the server's object groups, such as "animal" for cats, dogs and birds. */
@Serializable
data class GroupFacet(
    val value: String = "",
    val count: Int = 0,
) {
    /**
     * What the `label` parameter takes for the whole group. The prefix keeps it
     * apart from an object or AI tag with the same name.
     */
    val filterValue: String get() = GROUP_FILTER_PREFIX + value
}

@Serializable
data class AiTagFacet(
    val value: String = "",
    val count: Int = 0,
)

@Serializable
data class LabelFacet(
    val value: String = "",
    val count: Int = 0,
    /** True when every occurrence is an AI tag rather than a detection. */
    val ai: Boolean = false,
)

@Serializable
data class FaceFacets(
    val people: List<PersonFacet> = emptyList(),
    val unknown: Int = 0,
)

@Serializable
data class PersonFacet(
    /** The filter token: `id:<person_id>` or `name:<name>`. */
    val value: String = "",
    val name: String = "",
    val count: Int = 0,
)

/** The server returns the persisted value after updating recording protection. */
@Serializable
data class RecordingSavedRequest(val saved: Boolean)

@Serializable
data class RecordingSavedResponse(@SerialName("is_saved") val isSaved: Boolean)
