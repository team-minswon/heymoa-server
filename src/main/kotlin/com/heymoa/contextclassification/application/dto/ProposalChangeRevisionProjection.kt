package com.heymoa.contextclassification.application.dto

import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus

data class ProposalChangeRevisionProjection(
    val proposalId: String,
    val revision: Long,
    val kind: ContextCandidateKind,
    val status: ContextCandidateStatus,
    val closeReason: ContextCandidateCloseReason?,
    val content: String,
    val originSequence: Long,
    val citations: List<ProposalCitationRef>,
    val metadata: String,
)
