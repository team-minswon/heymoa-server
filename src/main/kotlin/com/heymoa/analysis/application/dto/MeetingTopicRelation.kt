package com.heymoa.analysis.application.dto

/** 요약 주제에 붙일 회의 안 관계입니다. 끝점은 판이 아니라 명제 ID 로 검토 항목에 붙습니다. */
data class MeetingTopicRelation(
    val sourceProposalId: String,
    val targetProposalId: String,
    val kind: String,
    val label: String,
)
