package com.heymoa.proposal.application.dto

import com.heymoa.proposal.domain.ProposalCloseReason
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.proposal.domain.ProposalStatus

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
