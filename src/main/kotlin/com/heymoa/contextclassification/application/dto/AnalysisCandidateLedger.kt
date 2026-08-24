package com.heymoa.contextclassification.application.dto

import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextEvidenceRole

data class AnalysisCandidateLedger(val snapshotKey: String, val candidates: List<AnalysisCandidateLedgerEntry>)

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

data class AnalysisCandidateEvidenceLink(val segmentId: String, val sequence: Long, val role: ContextEvidenceRole)
