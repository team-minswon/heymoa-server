package com.heymoa.contextclassification.application.dto

import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateOperation
import com.heymoa.contextclassification.domain.ContextCandidateRevisionSource
import com.heymoa.contextclassification.domain.ContextCandidateStatus

data class ProposalRevisionProjection(
    val proposalId: String,
    val revision: Long,
    val kind: ContextCandidateKind,
    val status: ContextCandidateStatus,
    val closeReason: ContextCandidateCloseReason?,
    val content: String,
    val operation: ContextCandidateOperation,
    val revisionSource: ContextCandidateRevisionSource,
    val citations: List<ProposalCitationProjection>,
    val originSequence: Long,
    val lastCitedSequence: Long,
    val aiSemanticRevisionCount: Int,
    val resolvesProposalId: String?,
    val metadata: String,
)
