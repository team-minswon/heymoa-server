package com.heymoa.contextclassification.application.dto

import com.heymoa.contextclassification.domain.ContextEvidenceRole
import com.querydsl.core.annotations.QueryProjection

data class ProposalCitationRowProjection @QueryProjection constructor(
    val proposalId: String,
    val revision: Long,
    val segmentId: String,
    val role: ContextEvidenceRole,
    val originChangeId: Long,
    val metadata: String,
    val sequence: Long,
    val text: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
)
