package com.heymoa.proposal.application.dto

import com.heymoa.shared.domain.ProposalCloseReason
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ProposalStatus

data class ProposalHeadProjection(
    val proposalId: String,
    val revision: Long,
    val kind: ProposalKind,
    val status: ProposalStatus,
    val closeReason: ProposalCloseReason?,
    val content: String,
    val originSequence: Long,
    val lastCitedSequence: Long,
    val aiSemanticRevisionCount: Int,
)
