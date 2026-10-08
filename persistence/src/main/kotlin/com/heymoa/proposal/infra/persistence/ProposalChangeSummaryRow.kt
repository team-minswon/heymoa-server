package com.heymoa.proposal.infra.persistence

import com.querydsl.core.annotations.QueryProjection

data class ProposalChangeSummaryRow @QueryProjection constructor(
    val changeId: Long,
    val operation: String,
    val sourceProposalId: String?,
    val runId: String,
)
