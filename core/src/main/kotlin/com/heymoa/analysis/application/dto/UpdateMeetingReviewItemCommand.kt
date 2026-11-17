package com.heymoa.analysis.application.dto

data class UpdateMeetingReviewItemCommand(
    val expectedReviewVersion: Long,
    val expectedItemRevision: Long,
    val content: String? = null,
    val included: Boolean? = null,
    val assignee: AssigneeChange? = null,
    val due: DueChange? = null,
    val decisions: List<DecisionChange> = emptyList(),
    val projectSelected: Boolean? = null,
)
