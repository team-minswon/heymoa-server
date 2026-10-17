package com.heymoa.proposal.application.dto

import com.heymoa.shared.domain.CitationRole

data class ProposalCitationRowProjection(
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
    val citationId: String? = null,
)
