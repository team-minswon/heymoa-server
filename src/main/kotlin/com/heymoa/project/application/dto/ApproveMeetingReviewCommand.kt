package com.heymoa.project.application.dto

/** 회의 확정. [requestBody] 는 같은 요청 재전송 대조에 그대로 씁니다. */
data class ApproveMeetingReviewCommand(
    val requestedBy: String,
    val noteId: String,
    val requestId: String,
    val reviewId: String,
    val reviewRevision: Long,
    val requestBody: String,
)
