package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.MeetingAnalysisRegion

/** 보관한 요청 본문에서 읽은, 콜백 결과가 가리켜도 되는 범위. */
data class MeetingAnalysisInputScope(
    val requestId: String,
    /** 요청 본문의 판. 옛 모양이면 null 입니다. */
    val schemaVersion: Int?,
    val noteId: String,
    val projectId: String,
    val requestedRegions: List<MeetingAnalysisRegion>,
    val references: Set<MeetingAnalysisReference>,
    val segments: Set<String>,
    /** 요청 `speakers` 의 화자 id. */
    val speakers: Set<String>,
    /** 요청 `participants` 의 계정·임시 참여자. */
    val participants: Set<Assignee>,
    /** 할 일(ACTION_ITEM) 명제 참조. 담당·기한은 이것에만 붙는다. */
    val actionItems: Set<MeetingAnalysisReference>,
) {
    fun covers(assignee: MeetingAssigneeReference) = when (assignee) {
        is MeetingAssigneeReference.Speaker -> assignee.speakerId in speakers
        is MeetingAssigneeReference.Participant -> assignee.person in participants
    }
}
