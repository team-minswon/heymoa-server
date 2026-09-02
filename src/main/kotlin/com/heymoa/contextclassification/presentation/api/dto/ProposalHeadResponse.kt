package com.heymoa.contextclassification.presentation.api.dto

import com.heymoa.contextclassification.application.dto.ProposalHeadProjection
import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus

data class ProposalHeadResponse(
    val proposalId: String,
    val revision: Long,
    val kind: ContextCandidateKind,
    val status: ContextCandidateStatus,
    val closeReason: ContextCandidateCloseReason?,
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
