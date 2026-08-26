package com.heymoa.contextclassification.presentation.api.dto

import com.heymoa.contextclassification.application.dto.ContextCandidateEvidenceProjection
import com.heymoa.contextclassification.application.dto.ContextCandidateOperation
import com.heymoa.contextclassification.application.dto.ContextCandidateRevisionHistoryProjection
import com.heymoa.contextclassification.application.dto.ContextCandidateRevisionProjection
import com.heymoa.contextclassification.application.dto.ContextCandidateRevisionSource
import com.heymoa.contextclassification.application.dto.ContextCandidateViewerProjection
import com.heymoa.contextclassification.application.dto.ContextClassificationAppliedRangeProjection
import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextClassificationRunStatus
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import java.time.format.DateTimeFormatterBuilder

private val CONTEXT_TIMESTAMP_FORMAT = DateTimeFormatterBuilder().appendInstant(3).toFormatter()

internal fun formatContextTimestamp(instant: java.time.Instant): String = CONTEXT_TIMESTAMP_FORMAT.format(instant)

data class ContextCandidateSnapshotResponse(
    val candidates: List<ContextCandidateRevisionResponse>,
    val appliedRanges: List<ContextClassificationAppliedRangeResponse>,
) {
    companion object {
        fun from(projection: ContextCandidateViewerProjection) = ContextCandidateSnapshotResponse(
            candidates = projection.candidates.map(ContextCandidateRevisionResponse::from),
            appliedRanges = projection.appliedRanges.map(ContextClassificationAppliedRangeResponse::from),
        )
    }
}

data class ContextCandidateRevisionHistoryResponse(
    val candidateId: String,
    val revisions: List<ContextCandidateRevisionResponse>,
) {
    companion object {
        fun from(projection: ContextCandidateRevisionHistoryProjection) = ContextCandidateRevisionHistoryResponse(
            candidateId = projection.candidateId,
            revisions = projection.revisions.map(ContextCandidateRevisionResponse::from),
        )
    }
}

data class ContextCandidateRevisionResponse(
    val candidateId: String,
    val revision: Long,
    val operation: ContextCandidateOperation,
    val revisionSource: ContextCandidateRevisionSource,
    val kind: ContextCandidateKind,
    val status: ContextCandidateStatus,
    val closeReason: ContextCandidateCloseReason?,
    val content: String,
    val createdSequence: Long,
    val lastEvidenceSequence: Long,
    val aiSemanticRevisionCount: Int,
    val resolvesCandidateId: String?,
    val evidence: List<ContextCandidateEvidenceResponse>,
) {
    companion object {
        fun from(projection: ContextCandidateRevisionProjection) = ContextCandidateRevisionResponse(
            candidateId = projection.candidateId,
            revision = projection.revision,
            operation = projection.operation,
            revisionSource = projection.revisionSource,
            kind = projection.kind,
            status = projection.status,
            closeReason = projection.closeReason,
            content = projection.content,
            createdSequence = projection.createdSequence,
            lastEvidenceSequence = projection.lastEvidenceSequence,
            aiSemanticRevisionCount = projection.aiSemanticRevisionCount,
            resolvesCandidateId = projection.resolvesCandidateId,
            evidence = projection.evidenceLinks.map(ContextCandidateEvidenceResponse::from),
        )
    }
}

data class ContextCandidateEvidenceResponse(
    val segmentId: String,
    val sequence: Long,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val text: String,
    val role: ContextEvidenceRole,
) {
    companion object {
        fun from(projection: ContextCandidateEvidenceProjection) = ContextCandidateEvidenceResponse(
            segmentId = projection.segmentId,
            sequence = projection.sequence,
            startedAtMs = projection.startedAtMs,
            endedAtMs = projection.endedAtMs,
            text = projection.text,
            role = projection.role,
        )
    }
}

enum class ContextClassificationApplyStatus {
    APPLIED,
    PARTIAL_RECORDED,
}

data class ContextClassificationAppliedRangeResponse(
    val runKey: String,
    val applyStatus: ContextClassificationApplyStatus,
    val fromSequence: Long,
    val toSequence: Long,
    val fromStartedAtMs: Long,
    val toEndedAtMs: Long,
    val rawDeltaSaturated: Boolean,
    val semanticUnitSaturated: Boolean,
    val appliedAt: String,
) {
    companion object {
        fun from(projection: ContextClassificationAppliedRangeProjection) = ContextClassificationAppliedRangeResponse(
            runKey = projection.runKey,
            applyStatus = projection.applyStatus.toPublicApplyStatus(),
            fromSequence = projection.fromSequence,
            toSequence = projection.toSequence,
            fromStartedAtMs = projection.fromStartedAtMs,
            toEndedAtMs = projection.toEndedAtMs,
            rawDeltaSaturated = projection.rawDeltaSaturated,
            semanticUnitSaturated = projection.semanticUnitSaturated,
            appliedAt = formatContextTimestamp(projection.appliedAt),
        )
    }
}

private fun ContextClassificationRunStatus.toPublicApplyStatus(): ContextClassificationApplyStatus = when (this) {
    ContextClassificationRunStatus.APPLIED -> ContextClassificationApplyStatus.APPLIED
    ContextClassificationRunStatus.PARTIAL_RECORDED -> ContextClassificationApplyStatus.PARTIAL_RECORDED
    else -> error("성공 적용 범위에 노출할 수 없는 상태입니다: $this")
}
