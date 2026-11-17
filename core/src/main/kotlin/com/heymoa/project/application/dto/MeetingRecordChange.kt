package com.heymoa.project.application.dto

import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.analysis.domain.Assignee
import com.heymoa.shared.domain.ProposalKind
import java.time.LocalDate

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

data class MeetingRecordChangesResult(val approvalVersion: Long, val items: List<Item>, val nextAfterId: String?) {
    data class Item(val change: MeetingRecordChange, val assignee: ResolvedAssignee?)
}
