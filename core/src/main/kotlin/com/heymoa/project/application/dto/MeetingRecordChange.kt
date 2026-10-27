package com.heymoa.project.application.dto

import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.Assignee
import com.heymoa.shared.domain.ProposalKind
import java.time.LocalDate

/**
 * 회의록에만 남기고 프로젝트에 반영하지 않은 결정·할 일 하나(APP-1459). [approvalVersion] 은 그 항목을 승인한 판이고,
 * [evidence] 는 인용 발화 ID 다 — 원문은 싣지 않는다.
 */
data class MeetingRecordChange(
    val itemId: String,
    val revision: Long,
    val noteId: String,
    val approvalVersion: Long,
    val kind: ProposalKind,
    val content: String,
    val assignee: Assignee?,
    val due: LocalDate?,
    val evidence: List<String>,
)

/** 승인 판 뒤 승인된 회의록 전용 항목 한 쪽. [nextAfterId] 가 있으면 다음 쪽이 있다. */
data class MeetingRecordChangesResult(val approvalVersion: Long, val items: List<Item>, val nextAfterId: String?) {
    /** [assignee] 는 조회 시점에 푼 담당 이름이다. */
    data class Item(val change: MeetingRecordChange, val assignee: ResolvedAssignee?)
}
