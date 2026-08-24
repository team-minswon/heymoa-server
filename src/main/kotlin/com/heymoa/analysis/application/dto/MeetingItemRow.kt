package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.MeetingItemKind
import com.querydsl.core.annotations.QueryProjection

/**
 * 항목 ⋈ 근거 ⋈ 세그먼트를 편 한 행. 근거가 없는 항목도 남겨야 하므로 left join이고,
 * 그때 세그먼트 세 필드가 전부 null이다.
 */
data class MeetingItemRow @QueryProjection constructor(
    val itemId: String,
    val kind: MeetingItemKind,
    val content: String,
    val segmentId: String?,
    val segmentText: String?,
    val segmentStartedAtMs: Long?,
)

/** 분석 항목이 채택한 최초 request 후보 revision 한 건. */
data class MeetingItemSourceCandidateRow @QueryProjection constructor(
    val meetingItemId: String,
    val candidateId: String,
    val candidateRevision: Long,
)
