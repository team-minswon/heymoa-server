package com.heymoa.contextclassification.application.dto

import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus

data class AnalysisCandidateLedgerEntry(
    val candidateId: String,
    val revision: Long,
    val kind: ContextCandidateKind,
    val status: ContextCandidateStatus,
    val closeReason: ContextCandidateCloseReason?,
    val content: String,
    val evidenceLinks: List<AnalysisCandidateEvidenceLink>,
    val createdSequence: Long?,
    val lastEvidenceSequence: Long?,
    val aiSemanticRevisionCount: Int?,
)
