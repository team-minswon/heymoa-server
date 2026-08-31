package com.heymoa.contextclassification.presentation.api.dto

import com.heymoa.contextclassification.application.dto.ContextCandidateDeliveryEvidence
import com.heymoa.contextclassification.application.dto.ContextCandidateOperationProjection
import com.heymoa.contextclassification.application.dto.ContextOperationCursor
import com.heymoa.contextclassification.application.dto.ContextOperationRevisionProjection
import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import com.heymoa.contextclassification.domain.ContextOperationType
import java.time.Instant

/**
 * wire 에서는 불투명 문자열이다. 소비자(heymoa-ai)는 마지막 행의 `cursor` 를 다음 조회의
 * `since` 로 그대로 넘길 뿐 내용을 해석하지 않는다 — 그래서 계약([PATTERN])은 일반 토큰만
 * 말하고, 내부 구조는 여기 [FORMAT] 에만 산다. 포맷을 바꿔도 계약이 안 바뀐다.
 */
object ContextOperationCursorCodec {
    /** wire 계약. 구조를 드러내지 않는다. */
    const val PATTERN = "^[A-Za-z0-9_-]{1,64}$"

    /** 내부 포맷 — `(created_at 마이크로초)-(run_id)-(output_ordinal)`. 계약이 아니다. */
    private val FORMAT = Regex("^[0-9]{1,18}-[0-9A-HJKMNP-TV-Z]{13}-[0-6]$")

    fun encode(cursor: ContextOperationCursor): String {
        val micros = cursor.createdAt.epochSecond * 1_000_000 + cursor.createdAt.nano / 1_000
        return "$micros-${cursor.runId}-${cursor.outputOrdinal}"
    }

    /** 내부 포맷이 아니면 [IllegalArgumentException] — GlobalExceptionHandler 가 400 으로 접는다. */
    fun decode(value: String): ContextOperationCursor {
        require(FORMAT.matches(value)) { "커서 형식이 올바르지 않습니다" }
        val (micros, runId, outputOrdinal) = value.split("-")
        val epochMicros = micros.toLong()
        return ContextOperationCursor(
            createdAt = Instant.ofEpochSecond(epochMicros / 1_000_000, epochMicros % 1_000_000 * 1_000),
            runId = runId,
            outputOrdinal = outputOrdinal.toInt(),
        )
    }
}

data class ContextCandidateOperationsResponse(val operations: List<ContextCandidateOperationRowResponse>) {
    companion object {
        fun from(operations: List<ContextCandidateOperationProjection>) = ContextCandidateOperationsResponse(
            operations.map(ContextCandidateOperationRowResponse::from),
        )
    }
}

data class ContextCandidateOperationRowResponse(
    val cursor: String,
    val operation: ContextOperationType,
    val candidateId: String,
    val revisions: List<ContextOperationRevisionResponse>,
    val addedEvidenceRevision: Long?,
    val addedEvidence: List<ContextOperationEvidenceResponse>,
) {
    companion object {
        fun from(operation: ContextCandidateOperationProjection) = ContextCandidateOperationRowResponse(
            cursor = ContextOperationCursorCodec.encode(operation.cursor),
            operation = operation.operation,
            candidateId = operation.candidateId,
            revisions = operation.revisions.map(ContextOperationRevisionResponse::from),
            addedEvidenceRevision = operation.addedEvidenceRevision,
            addedEvidence = operation.addedEvidence.map(ContextOperationEvidenceResponse::from),
        )
    }
}

data class ContextOperationRevisionResponse(
    val candidateId: String,
    val revision: Long,
    val kind: ContextCandidateKind,
    val status: ContextCandidateStatus,
    val closeReason: ContextCandidateCloseReason?,
    val content: String,
    val createdSequence: Long,
    val evidence: List<ContextOperationEvidenceResponse>,
) {
    companion object {
        fun from(revision: ContextOperationRevisionProjection) = ContextOperationRevisionResponse(
            candidateId = revision.candidateId,
            revision = revision.revision,
            kind = revision.kind,
            status = revision.status,
            closeReason = revision.closeReason,
            content = revision.content,
            createdSequence = revision.createdSequence,
            evidence = revision.evidence.map(ContextOperationEvidenceResponse::from),
        )
    }
}

data class ContextOperationEvidenceResponse(val segmentId: String, val sequence: Long, val role: ContextEvidenceRole) {
    companion object {
        fun from(evidence: ContextCandidateDeliveryEvidence) = ContextOperationEvidenceResponse(
            segmentId = evidence.segmentId,
            sequence = evidence.sequence,
            role = evidence.role,
        )
    }
}
