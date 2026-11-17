package com.heymoa.analysis.application.dto

data class MeetingReviewSuggestions(
    val replacements: List<MeetingRelationsResult.ProjectRelation>,
    val taskChanges: List<MeetingRelationsResult.TaskChange>,
    val assignment: MeetingItemEnrichmentResult.Assignment? = null,
)
