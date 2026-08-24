package com.heymoa.contextclassification.application.dto

import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextClassificationRunStatus
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import com.heymoa.note.application.event.NoteTopicEvent
import java.time.Instant

sealed interface ContextOutboxDelivery {
    val eventId: String
    val noteId: String
    val occurredAt: Instant
}

data class ContextCandidateDelivery(
    override val eventId: String,
    override val noteId: String,
    override val occurredAt: Instant,
    val changes: List<ContextCandidateDeliveryChange>,
) : ContextOutboxDelivery

data class ContextCandidateDeliveryChange(
    val changeOrdinal: Int,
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
    val evidenceLinks: List<ContextCandidateDeliveryEvidence>,
)

data class ContextCandidateDeliveryEvidence(val segmentId: String, val sequence: Long, val role: ContextEvidenceRole)

data class ContextClassificationBatchDelivery(
    override val eventId: String,
    override val noteId: String,
    override val occurredAt: Instant,
    val range: ContextClassificationAppliedRangeProjection,
) : ContextOutboxDelivery

data class NoteContextCandidateChangedEvent(
    val eventId: String,
    override val noteId: String,
    val changeOrdinal: Int,
    val occurredAt: Instant,
    val candidate: ContextCandidateRevisionProjection,
) : NoteTopicEvent

data class NoteContextClassificationBatchAppliedEvent(
    val eventId: String,
    override val noteId: String,
    val occurredAt: Instant,
    val range: ContextClassificationAppliedRangeProjection,
) : NoteTopicEvent
