package com.heymoa.contextclassification.application.dto

import com.querydsl.core.annotations.QueryProjection

data class ProposalChangeSummaryProjection @QueryProjection constructor(
    val changeId: Long,
    val operation: String,
    val sourceProposalId: String?,
    val runId: String,
)
