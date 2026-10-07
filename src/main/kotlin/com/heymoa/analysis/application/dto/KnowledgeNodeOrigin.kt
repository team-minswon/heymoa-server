package com.heymoa.analysis.application.dto

import com.heymoa.proposal.domain.ProposalKind
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

/** 지식 노드의 내용과 출처. 사람이 옛 결정을 끝낼지 고르려면 무엇을 어느 회의에서 언제 확정했는지 보여야 한다. */
data class KnowledgeNodeOrigin @QueryProjection constructor(
    val itemId: String,
    val revision: Long,
    val kind: ProposalKind,
    val content: String,
    val noteId: String,
    val noteTitle: String,
    val approvedAt: Instant,
    val endedAt: Instant?,
)
