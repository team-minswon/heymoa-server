package com.heymoa.contextclassification.application.dto

/** 변경 하나의 불변 스냅샷. 판의 인용은 그 변경이 더한 것만 싣고 뒤의 REAFFIRM 은 자기 변경의 [addedCitations] 로 나간다. */
data class ProposalChangeProjection(
    val cursor: Long,
    val operation: String,
    val proposalId: String,
    val revisions: List<ProposalChangeRevisionProjection>,
    val addedCitationsRevision: Long?,
    val addedCitations: List<ProposalCitationRef>,
    val metadata: String,
)
