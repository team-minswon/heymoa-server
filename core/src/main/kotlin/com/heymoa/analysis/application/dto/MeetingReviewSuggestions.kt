package com.heymoa.analysis.application.dto

/**
 * 검토 항목 하나에 대한 분석의 제안입니다. 받을지는 사람이 고릅니다. 대체는 확정의 끝낼 노드로, 기존 할 일 변경은 할 일 API 로,
 * 담당과 기한은 항목 수정으로 받습니다.
 */
data class MeetingReviewSuggestions(
    val replacements: List<MeetingRelationsResult.ProjectRelation>,
    val taskChanges: List<MeetingRelationsResult.TaskChange>,
    val assignment: MeetingItemEnrichmentResult.Assignment? = null,
)
