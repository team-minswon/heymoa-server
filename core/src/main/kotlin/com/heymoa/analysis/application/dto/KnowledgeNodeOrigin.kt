package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.ReviewOriginalProposalRef
import com.heymoa.shared.domain.ProposalKind
import java.time.Instant

data class KnowledgeNodeOrigin(
    val itemId: String,
    val revision: Long,
    val kind: ProposalKind,
    val content: String,
    val noteId: String?,
    val noteTitle: String?,
    val approvedAt: Instant,
    val endedAt: Instant?,
    val originalProposalRef: ReviewOriginalProposalRef?,
)
