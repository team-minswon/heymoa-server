package com.heymoa.proposal.presentation.api.dto

import com.heymoa.proposal.application.dto.ProposalHeadProjection
import com.heymoa.proposal.domain.ProposalCloseReason
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.proposal.domain.ProposalStatus

data class ProposalHeadResponse(
    val proposalId: String,
    val revision: Long,
    val kind: ProposalKind,
    val status: ProposalStatus,
    val closeReason: ProposalCloseReason?,
    val content: String,
    val createdSequence: Long,
    val lastEvidenceSequence: Long,
    val aiSemanticRevisionCount: Int,
) {
    companion object {
        fun from(head: ProposalHeadProjection) = ProposalHeadResponse(
            head.proposalId,
            head.revision,
            head.kind,
            head.status,
            head.closeReason,
            head.content,
            head.originSequence,
            head.lastCitedSequence,
            head.aiSemanticRevisionCount,
        )
    }
}
