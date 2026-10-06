package com.heymoa.analysis.application.dto

/**
 * 검토 항목 하나에 대한 분석의 제안. 사람이 받을지 고릅니다 — 대체는 확정의 끝낼 노드로, 기존 할 일 변경은 할 일 API 로,
 * 담당 · 기한은 항목 수정으로.
 */
data class MeetingReviewSuggestions(
    val replacements: List<MeetingRelationsResult.ProjectRelation>,
    val taskChanges: List<MeetingRelationsResult.TaskChange>,
    val assignment: MeetingItemEnrichmentResult.Assignment? = null,
)
