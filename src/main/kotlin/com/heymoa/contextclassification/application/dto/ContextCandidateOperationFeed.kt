package com.heymoa.contextclassification.application.dto

import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextOperationType

/**
 * operation 하나가 만든 변경의 불변 스냅샷이다. 같은 커서는 언제 읽어도 같은 내용을 낸다 —
 * revision 의 evidence 는 그 operation 이 붙인 것만 싣고, 이후 REAFFIRM 이 더한 근거는
 * 그 REAFFIRM operation 의 [addedEvidence] 로만 나간다.
 *
 * [cursor] 는 `context_operation_events.feed_seq` 다. run 이나 event 의 `created_at` 을 쓰지
 * 않는 이유 — wall clock 이라 인스턴스 간 시계가 어긋나면 나중에 커밋된 행이 이전 커서 뒤로
 * 영구히 숨는다. 시퀀스는 노트 락 획득 후에 뽑혀 노트 안에서 커밋 순서와 일치한다 (APP-497).
 */
data class ContextCandidateOperationProjection(
    val cursor: Long,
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
