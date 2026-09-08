package com.heymoa.analysis.application.dto

data class UpdateMeetingReviewItemCommand(
    val expectedReviewVersion: Long,
    val expectedItemRevision: Long,
    val content: String? = null,
    val included: Boolean? = null,
    val assignee: ReviewTextChange? = null,
    val due: ReviewTextChange? = null,
)

/** wrapper 부재는 미변경, value null은 명시적 해제입니다. */
data class ReviewTextChange(val value: String?)
