package com.heymoa.analysis.application.dto

data class UpdateMeetingReviewItemCommand(
    val expectedReviewVersion: Long,
    val expectedItemRevision: Long,
    val content: String? = null,
    val included: Boolean? = null,
    val assignee: ReviewTextChange? = null,
    val due: ReviewTextChange? = null,
)
