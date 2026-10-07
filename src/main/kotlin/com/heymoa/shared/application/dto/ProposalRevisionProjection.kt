package com.heymoa.shared.application.dto

import com.heymoa.shared.domain.ProposalCloseReason
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ProposalOperationKind
import com.heymoa.shared.domain.ProposalRevisionSource
import com.heymoa.shared.domain.ProposalStatus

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
