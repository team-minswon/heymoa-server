package com.heymoa.project.domain

import com.heymoa.proposal.domain.ProposalKind

/** 승인 항목의 값. 형식(빈 값·중복 근거)은 요청 DTO 가 이미 걸렀으므로 여기서는 호출자 계약만 지킨다. */
data class ApprovedKnowledgeItemValues(
    val content: String,
    val current: Boolean,
    val taskStatus: KnowledgeTaskStatus?,
    val assigneeText: String?,
    val dueText: String?,
    val evidenceIds: List<String>,
) {
    init {
        require(content.isNotEmpty()) { "승인 항목 내용은 비어 있을 수 없습니다." }
        require(assigneeText?.isBlank() != true && dueText?.isBlank() != true) { "담당·기한 원문은 공백일 수 없습니다." }
        require(evidenceIds.distinct().size == evidenceIds.size) { "근거 ID 가 중복됩니다." }
    }

    /** ACTION_ITEM 만 업무 상태를 가진다. */
    fun matchesKind(kind: ProposalKind) = (kind == ProposalKind.ACTION_ITEM) == (taskStatus != null)
}
