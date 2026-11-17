package com.heymoa.project.infra.persistence

import com.heymoa.analysis.infra.persistence.AssigneeEmbeddable
import com.heymoa.project.domain.KnowledgeEndpointKind
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.ProposalKind
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant
import java.time.LocalDate

data class KnowledgeNodeRow @QueryProjection constructor(
    val itemId: String,
    val revision: Long,
    val kind: ProposalKind,
    val content: String,
    val endedAt: Instant?,
)

data class ProjectTaskRow @QueryProjection constructor(
    val id: String,
    val revision: Long,
    val content: String,
    val taskStatus: KnowledgeTaskStatus,
    val assignee: AssigneeEmbeddable?,
    val due: LocalDate?,
)

data class KnowledgeRelationRow @QueryProjection constructor(
    val id: String,
    val sourceKind: KnowledgeEndpointKind,
    val sourceId: String,
    val targetKind: KnowledgeEndpointKind,
    val targetId: String,
    val kind: String,
    val label: String,
    val definitionVersion: Long,
    val reason: String?,
    val conditions: String?,
    val endedAt: Instant?,
)

data class KnowledgeEvidenceRow @QueryProjection constructor(
    val segmentId: String,
    val noteId: String,
    val text: String,
    val startedAtMs: Long,
)
