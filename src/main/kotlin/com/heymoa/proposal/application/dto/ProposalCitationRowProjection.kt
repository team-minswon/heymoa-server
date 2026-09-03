package com.heymoa.proposal.application.dto

import com.heymoa.proposal.domain.CitationRole
import com.querydsl.core.annotations.QueryProjection

data class ProposalCitationRowProjection @QueryProjection constructor(
    val proposalId: String,
    val revision: Long,
    val segmentId: String,
    val role: CitationRole,
    val originChangeId: Long,
    val metadata: String,
    val sequence: Long,
    val text: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
)
