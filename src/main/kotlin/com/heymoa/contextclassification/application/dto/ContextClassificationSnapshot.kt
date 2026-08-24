package com.heymoa.contextclassification.application.dto

import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus

data class ContextSnapshotSegment(
    val segmentId: String,
    val sequence: Long,
    val text: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
)

data class ContextCandidateHead(
    val candidateId: String,
    val ordinal: Int,
    val revisionNo: Long,
    val kind: ContextCandidateKind,
    val status: ContextCandidateStatus,
    val closeReason: ContextCandidateCloseReason?,
    val content: String,
    val createdSequence: Long,
    val lastEvidenceSequence: Long,
    val aiSemanticRevisionCount: Int,
)

data class ContextClassificationSnapshotMaterial(
    val schemaVersion: Int,
    val noteId: String,
    val afterSequence: Long,
    val toSequence: Long,
    val maxSequence: Long,
    val meetingEnded: Boolean,
    val boundarySequence: Long?,
    val contextWindow: List<ContextSnapshotSegment>,
    val batch: List<ContextSnapshotSegment>,
    val candidateHeads: List<ContextCandidateHead>,
)

data class ContextClassificationSnapshot(val snapshotKey: String, val material: ContextClassificationSnapshotMaterial)
