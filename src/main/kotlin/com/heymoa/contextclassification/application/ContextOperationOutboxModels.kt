package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ContextCandidateDeliveryChange
import com.heymoa.contextclassification.application.dto.ContextCandidateDeliveryEvidence
import com.heymoa.contextclassification.application.dto.ContextCandidateOperation
import com.heymoa.contextclassification.application.dto.ContextCandidateRevisionSource
import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import java.time.Instant

internal data class OutboxScope(val workspaceId: String, val projectId: String, val noteId: String, val runKey: String)

internal data class OutboxResult(
    val ordinal: Int,
    val revision: OutboxRevision,
    val evidence: List<ContextCandidateDeliveryEvidence>,
)

internal data class OutboxRevision(
    val candidateId: String,
    val revision: Long,
    val kind: ContextCandidateKind,
    val status: ContextCandidateStatus,
    val closeReason: ContextCandidateCloseReason?,
    val content: String,
    val sourceRunKey: String,
    val createdSequence: Long,
    val lastEvidenceSequence: Long,
    val semanticCount: Int,
    /** RESOLVE 결과로 태어난 후보면 원래 Question 의 id 다. 후속 revision 에서도 유지된다. */
    val resolvesCandidateId: String?,
    val createdAt: Instant,
) {
    fun validateStatus(json: StrictOutboxJsonReader) {
        val valid =
            (status == ContextCandidateStatus.OPEN && closeReason == null) ||
                (status == ContextCandidateStatus.CLOSED && closeReason == ContextCandidateCloseReason.RETRACTED) ||
                (
                    status == ContextCandidateStatus.CLOSED &&
                        closeReason == ContextCandidateCloseReason.RESOLVED &&
                        kind == ContextCandidateKind.QUESTION
                    )
        if (!valid) json.fail("revision status 행렬이 올바르지 않습니다")
    }

    fun sameIdentity(other: OutboxRevision) = kind == other.kind && status == other.status &&
        closeReason == other.closeReason && createdSequence == other.createdSequence

    fun sameCore(other: OutboxRevision) = kind == other.kind && createdSequence == other.createdSequence &&
        content == other.content

    fun change(
        operation: ContextCandidateOperation,
        ordinal: Int,
        resolvesCandidateId: String?,
        evidence: List<ContextCandidateDeliveryEvidence>,
    ) = ContextCandidateDeliveryChange(
        ordinal,
        candidateId,
        revision,
        operation,
        ContextCandidateRevisionSource.LIVE,
        kind,
        status,
        closeReason,
        content,
        createdSequence,
        lastEvidenceSequence,
        semanticCount,
        resolvesCandidateId,
        evidence,
    )
}
