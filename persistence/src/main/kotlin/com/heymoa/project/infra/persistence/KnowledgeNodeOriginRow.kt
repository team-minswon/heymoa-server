package com.heymoa.project.infra.persistence

import com.heymoa.analysis.application.dto.KnowledgeNodeOrigin
import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.shared.domain.ProposalKind
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

/** Querydsl 이 읽는 행이다. `@QueryProjection` 은 영속 모듈에만 있고 포트에는 [KnowledgeNodeOrigin] 으로 나간다. */
data class KnowledgeNodeOriginRow @QueryProjection constructor(
    val itemId: String,
    val revision: Long,
    val kind: ProposalKind,
    val content: String,
    val noteId: String?,
    val noteTitle: String?,
    val approvedAt: Instant,
    val endedAt: Instant?,
    val proposalId: String?,
    val proposalRevision: Long?,
) {
    fun toProjection() = KnowledgeNodeOrigin(
        itemId,
        revision,
        kind,
        content,
        noteId,
        noteTitle,
        approvedAt,
        endedAt,
        proposalId?.let { ReviewOriginalProposalRef(it, checkNotNull(proposalRevision)) },
    )
}
