package com.heymoa.contextclassification.application.dto

import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextOperationType
import java.time.Instant

/**
 * operation 피드의 커서다. `context_operation_events.created_at` 기준 복합 커서이고
 * run 의 `created_at` 을 쓰지 않는다 — run 행은 apply 전에 먼저 커밋되는 짧은 tx 가 만들어
 * 순서가 뒤집힐 수 있지만, operation event 는 노트 락 안의 apply tx 가 쓰므로 커서 뒤로
 * 행이 끼어들지 않는다 (APP-497).
 */
data class ContextOperationCursor(val createdAt: Instant, val runId: String, val outputOrdinal: Int)

/**
 * operation 하나가 만든 변경의 불변 스냅샷이다. 같은 커서는 언제 읽어도 같은 내용을 낸다 —
 * revision 의 evidence 는 그 operation 이 붙인 것만 싣고, 이후 REAFFIRM 이 더한 근거는
 * 그 REAFFIRM operation 의 [addedEvidence] 로만 나간다.
 */
data class ContextCandidateOperationProjection(
    val cursor: ContextOperationCursor,
    val operation: ContextOperationType,
    val candidateId: String,
    val revisions: List<ContextOperationRevisionProjection>,
    /** [addedEvidence] 가 붙은 revision 번호. REAFFIRM 이 아니면 null 이다. */
    val addedEvidenceRevision: Long?,
    val addedEvidence: List<ContextCandidateDeliveryEvidence>,
)

data class ContextOperationRevisionProjection(
    val candidateId: String,
    val revision: Long,
    val kind: ContextCandidateKind,
    val status: ContextCandidateStatus,
    val closeReason: ContextCandidateCloseReason?,
    val content: String,
    val createdSequence: Long,
    val evidence: List<ContextCandidateDeliveryEvidence>,
)
