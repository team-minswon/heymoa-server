package com.heymoa.project.presentation.api.dto

import com.heymoa.analysis.presentation.api.dto.AssigneeResponse
import com.heymoa.project.application.dto.MeetingRecordChangesResult
import com.heymoa.shared.domain.ProposalKind
import java.time.LocalDate

/**
 * 회의록 전용 결정·할 일 변경분(APP-1459). [hasMore] 면 [nextCursor] 로 다음 쪽을 읽고, 마지막 쪽의 [approvalVersion] 이 다음
 * 따라잡기의 `since` 입니다(지식 변경분과 같습니다). 끝난 항목 목록은 없습니다 — 회의록 전용 항목은 노트 삭제로만 사라집니다.
 */
data class MeetingRecordChangesResponse(
    val approvalVersion: Long,
    val items: List<MeetingRecordChangeResponse>,
    val hasMore: Boolean,
    val nextCursor: String?,
) {
    companion object {
        fun from(result: MeetingRecordChangesResult) = MeetingRecordChangesResponse(
            result.approvalVersion,
            result.items.map(MeetingRecordChangeResponse::from),
            result.nextAfterId != null,
            result.nextAfterId?.let { ProjectKnowledgeChangeCursorCodec.encode(result.approvalVersion, it) },
        )
    }
}

/** [approvalVersion] 은 그 항목을 승인한 판, [evidence] 는 인용 발화 ID 입니다. 원문은 싣지 않습니다. */
data class MeetingRecordChangeResponse(
    val itemId: String,
    val revision: Long,
    val noteId: String,
    val approvalVersion: Long,
    val kind: ProposalKind,
    val content: String,
    val assignee: AssigneeResponse?,
    val due: LocalDate?,
    val evidence: List<String>,
) {
    companion object {
        fun from(item: MeetingRecordChangesResult.Item) = MeetingRecordChangeResponse(
            item.change.itemId,
            item.change.revision,
            item.change.noteId,
            item.change.approvalVersion,
            item.change.kind,
            item.change.content,
            item.assignee?.let(AssigneeResponse::from),
            item.change.due,
            item.change.evidence,
        )
    }
}
