package com.heymoa.proposal.infra.persistence

import com.heymoa.proposal.application.dto.ProposalCitationRowProjection
import com.heymoa.shared.domain.CitationRole
import com.querydsl.core.annotations.QueryProjection

data class ProposalCitationRow @QueryProjection constructor(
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
) {
    fun toProjection(): ProposalCitationRowProjection = ProposalCitationRowProjection(
        proposalId,
        revision,
        segmentId,
        role,
        originChangeId,
        metadata,
        sequence,
        text,
        startedAtMs,
        endedAtMs,
        citationId,
    )
}
