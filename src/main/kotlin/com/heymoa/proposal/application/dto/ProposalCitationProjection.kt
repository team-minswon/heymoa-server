package com.heymoa.proposal.application.dto

import com.heymoa.proposal.domain.CitationRole

data class ProposalCitationProjection(
    val segmentId: String,
    val sequence: Long,
    val role: CitationRole,
    val text: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val metadata: String,
)
