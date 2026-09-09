package com.heymoa.project.application.dto

/** 사람이 비교 제안 중 고른 관계·효과와 그 근거 판입니다. [requestBody] 는 같은 요청 재전송 대조에 그대로 씁니다. */
data class ApproveMeetingReviewCommand(
    val basis: MeetingApprovalBasisCommand,
    val requestId: String,
    val requestBody: String,
    val relations: List<MeetingApprovalRelation>,
    val effects: ProjectApprovalEffects,
)
