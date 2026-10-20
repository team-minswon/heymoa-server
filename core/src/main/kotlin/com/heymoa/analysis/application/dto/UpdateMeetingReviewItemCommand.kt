package com.heymoa.analysis.application.dto

data class UpdateMeetingReviewItemCommand(
    val expectedReviewVersion: Long,
    val expectedItemRevision: Long,
    val content: String? = null,
    val included: Boolean? = null,
    val assignee: AssigneeChange? = null,
    val due: DueChange? = null,
    /** 준 대상의 선택만 바꾼다. 비어 있으면 모든 선택을 유지한다. */
    val decisions: List<DecisionChange> = emptyList(),
    val projectSelected: Boolean? = null,
)
