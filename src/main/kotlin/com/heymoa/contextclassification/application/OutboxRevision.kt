package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ContextCandidateDeliveryChange
import com.heymoa.contextclassification.application.dto.ContextCandidateDeliveryEvidence
import com.heymoa.contextclassification.application.dto.ContextCandidateOperation
import com.heymoa.contextclassification.application.dto.ContextCandidateRevisionSource
import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus

internal data class OutboxRevision(
    val candidateId: String,
    val revision: Long,
    val kind: ContextCandidateKind,
    val status: ContextCandidateStatus,
    val closeReason: ContextCandidateCloseReason?,
    val content: String,
    val createdSequence: Long,
    val lastEvidenceSequence: Long,
    val semanticCount: Int,
    /** RESOLVE 결과로 태어난 후보면 원래 Question 의 id 다. 후속 revision 에서도 유지된다. */
    val resolvesCandidateId: String?,
) {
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
