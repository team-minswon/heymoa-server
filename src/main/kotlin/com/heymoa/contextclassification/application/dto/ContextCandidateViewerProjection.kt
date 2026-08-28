package com.heymoa.contextclassification.application.dto

import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextClassificationRunStatus
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import java.time.Instant

enum class ContextCandidateOperation {
    CREATE,
    AMEND,
    CORRECT,
    RETRACT,
    RESOLVE,
}

enum class ContextCandidateRevisionSource {
    LIVE,
}

data class ContextCandidateViewerProjection(
    val candidates: List<ContextCandidateRevisionProjection>,
    val appliedRanges: List<ContextClassificationAppliedRangeProjection>,
)

data class ContextCandidateRevisionHistoryProjection(
    val candidateId: String,
    val revisions: List<ContextCandidateRevisionProjection>,
)

data class ContextCandidateRevisionProjection(
    val candidateId: String,
    val revision: Long,
    val kind: ContextCandidateKind,
    val status: ContextCandidateStatus,
    val closeReason: ContextCandidateCloseReason?,
    val content: String,
    val operation: ContextCandidateOperation,
    val revisionSource: ContextCandidateRevisionSource,
    val evidenceLinks: List<ContextCandidateEvidenceProjection>,
    val createdSequence: Long,
    val lastEvidenceSequence: Long,
    val aiSemanticRevisionCount: Int,
    val resolvesCandidateId: String?,
)

data class ContextCandidateEvidenceProjection(
    val segmentId: String,
    val sequence: Long,
    val role: ContextEvidenceRole,
    val text: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
)

data class ContextTranscriptDisplayMetadata(
    val segmentId: String,
    val sequence: Long,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val text: String,
)

data class ContextClassificationAppliedRangeProjection(
    val runKey: String,
    val fromSequence: Long,
    val toSequence: Long,
    val fromStartedAtMs: Long,
    val toEndedAtMs: Long,
    val applyStatus: ContextClassificationRunStatus,
    val rawDeltaSaturated: Boolean,
    val semanticUnitSaturated: Boolean,
    val appliedAt: Instant,
)
