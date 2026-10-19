package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.shared.domain.ProposalKind
import java.time.Instant

/**
 * 지식 노드의 내용과 출처. 사람이 옛 결정을 끝낼지 고르려면 무엇을 어느 회의에서 언제 확정했는지 보여야 한다.
 * Querydsl 투영 생성자는 영속 모듈의 `KnowledgeNodeOriginRow` 가 갖고, 이 타입으로 옮겨 돌려준다.
 */
data class KnowledgeNodeOrigin(
    val itemId: String,
    val revision: Long,
    val kind: ProposalKind,
    val content: String,
    val noteId: String?,
    val noteTitle: String?,
    val approvedAt: Instant,
    val endedAt: Instant?,
    /** 이 노드가 된 검토 항목의 원래 명제. 사람이 더한 항목이면 null 이다. */
    val originalProposalRef: ReviewOriginalProposalRef?,
)
