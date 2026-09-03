package com.heymoa.proposal.application.dto

import com.heymoa.proposal.domain.ProposalCloseReason
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.proposal.domain.ProposalOperationKind
import com.heymoa.proposal.domain.ProposalRevisionSource
import com.heymoa.proposal.domain.ProposalStatus

data class ProposalRevisionProjection(
    val proposalId: String,
    val revision: Long,
    val kind: ProposalKind,
    val status: ProposalStatus,
    val closeReason: ProposalCloseReason?,
    val content: String,
    val operation: ProposalOperationKind,
    val revisionSource: ProposalRevisionSource,
    val citations: List<ProposalCitationProjection>,
    val originSequence: Long,
    val lastCitedSequence: Long,
    val aiSemanticRevisionCount: Int,
    val resolvesProposalId: String?,
    val metadata: String,
)
