package com.heymoa.proposal.application.dto

import com.heymoa.shared.domain.ProposalCloseReason
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ProposalStatus

data class AnalysisCandidateLedgerEntry(
    val candidateId: String,
    val revision: Long,
    val kind: ProposalKind,
    val status: ProposalStatus,
    val closeReason: ProposalCloseReason?,
    val content: String,
    val evidenceLinks: List<AnalysisCandidateEvidenceLink>,
    val createdSequence: Long?,
    val lastEvidenceSequence: Long?,
    val aiSemanticRevisionCount: Int?,
)
