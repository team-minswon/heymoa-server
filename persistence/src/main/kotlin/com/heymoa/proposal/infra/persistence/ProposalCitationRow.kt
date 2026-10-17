package com.heymoa.proposal.infra.persistence

import com.heymoa.proposal.application.dto.ProposalCitationRowProjection
import com.heymoa.shared.domain.CitationRole
import com.querydsl.core.annotations.QueryProjection

/** Querydsl 이 읽는 행이다. `@QueryProjection` 은 영속 모듈에만 있고 포트에는 [ProposalCitationRowProjection] 으로 나간다. */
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
