package com.heymoa.contextclassification.presentation.api.dto

import com.heymoa.contextclassification.application.ContextClassificationRunResult
import com.heymoa.contextclassification.application.dto.ContextCandidateHead
import com.heymoa.contextclassification.application.dto.ContextClassificationSnapshot
import com.heymoa.contextclassification.application.dto.ContextSnapshotSegment
import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextClassificationRunStatus
import java.time.format.DateTimeFormatterBuilder

data class ContextSnapshotSegmentResponse(
    val segmentId: String,
    val sequence: Long,
    val text: String,
    /** 회의 축 좌표다. 정렬 기준으로 쓰지 않는다 — 재연결 drain 때문에 `sequence` 와 어긋날 수 있다. */
    val startedAtMs: Long,
    val endedAtMs: Long,
) {
    companion object {
        fun from(segment: ContextSnapshotSegment) = ContextSnapshotSegmentResponse(
            segment.segmentId,
            segment.sequence,
            segment.text,
            segment.startedAtMs,
            segment.endedAtMs,
        )
    }
}

data class ContextClassificationBatchResponse(
    val fromSequence: Long,
    val toSequence: Long,
    val segments: List<ContextSnapshotSegmentResponse>,
)

data class ContextCandidateResponse(
    val candidateId: String,
    val ordinal: Int,
    val revision: Long,
    val kind: ContextCandidateKind,
    val status: ContextCandidateStatus,
    val closeReason: ContextCandidateCloseReason?,
    val content: String,
    val createdSequence: Long,
    val lastEvidenceSequence: Long,
    val aiSemanticRevisionCount: Int,
) {
    companion object {
        fun from(candidate: ContextCandidateHead) = ContextCandidateResponse(
            candidate.candidateId,
            candidate.ordinal,
            candidate.revisionNo,
            candidate.kind,
            candidate.status,
            candidate.closeReason,
            candidate.content,
            candidate.createdSequence,
            candidate.lastEvidenceSequence,
            candidate.aiSemanticRevisionCount,
        )
    }
}

data class ContextClassificationSnapshotResponse(
    val schemaVersion: Int,
    val snapshotKey: String,
    val noteId: String,
    val meetingEnded: Boolean,
    val maxSequence: Long,
    val boundarySequence: Long?,
    val batch: ContextClassificationBatchResponse,
    val beforeSequence: List<ContextSnapshotSegmentResponse>,
    val candidates: List<ContextCandidateResponse>,
) {
    companion object {
        fun from(snapshot: ContextClassificationSnapshot): ContextClassificationSnapshotResponse {
            val material = snapshot.material
            return ContextClassificationSnapshotResponse(
                material.schemaVersion,
                snapshot.snapshotKey,
                material.noteId,
                material.meetingEnded,
                material.maxSequence,
                material.boundarySequence,
                ContextClassificationBatchResponse(
                    material.afterSequence + 1,
                    material.toSequence,
                    material.batch.map(ContextSnapshotSegmentResponse::from),
                ),
                material.contextWindow.map(ContextSnapshotSegmentResponse::from),
                material.candidateHeads.map(ContextCandidateResponse::from),
            )
        }
    }
}

data class ContextClassificationRunResponse(
    val runKey: String,
    val payloadHash: String,
    val conflictingPayloadHash: String?,
    val status: ContextClassificationRunStatus,
    val appliedOperationCount: Int,
    val appliedSemanticUnitCount: Int,
    val appliedAt: String?,
) {
    companion object {
        fun from(result: ContextClassificationRunResult) = ContextClassificationRunResponse(
            result.runKey,
            result.payloadHash,
            result.conflictingPayloadHash,
            result.status,
            result.appliedOperationCount,
            result.appliedSemanticUnitCount,
            result.appliedAt?.let(APPLIED_AT_FORMAT::format),
        )

        private val APPLIED_AT_FORMAT = DateTimeFormatterBuilder().appendInstant(3).toFormatter()
    }
}
