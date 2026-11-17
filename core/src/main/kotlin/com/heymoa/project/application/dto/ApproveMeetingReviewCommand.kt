package com.heymoa.project.application.dto

data class ApproveMeetingReviewCommand(
    val requestedBy: String,
    val noteId: String,
    val requestId: String,
    val reviewId: String,
    val reviewRevision: Long,
    val requestBody: String,
)
