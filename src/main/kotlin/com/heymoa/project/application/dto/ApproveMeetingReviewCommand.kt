package com.heymoa.project.application.dto

/** 회의 확정. [endNodeIds] 는 사람이 끝내기로 고른 기존 노드이고, [requestBody] 는 같은 요청 재전송 대조에 그대로 씁니다. */
data class ApproveMeetingReviewCommand(
    val requestedBy: String,
    val noteId: String,
    val requestId: String,
    val reviewId: String,
    val reviewRevision: Long,
    val endNodeIds: List<String>,
    val requestBody: String,
)
