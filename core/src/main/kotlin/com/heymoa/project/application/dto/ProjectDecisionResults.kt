package com.heymoa.project.application.dto

import com.heymoa.shared.domain.ProposalKind
import java.time.Instant

data class ProjectDecisionNote(val noteId: String, val title: String?)

data class ProjectDecisionLink(val decisionId: String, val content: String)

data class ProjectDecisionEnd(
    val endedAt: Instant,
    val endedBy: String?,
    val reason: String?,
    val note: ProjectDecisionNote?,
    val supersededBy: ProjectDecisionLink?,
)

data class ProjectDecisionResult(
    val decisionId: String,
    val revision: Long,
    val content: String,
    val current: Boolean,
    val edited: Boolean,
    val createdBy: String?,
    val decidedAt: Instant,
    val note: ProjectDecisionNote?,
    val end: ProjectDecisionEnd?,
)

data class ProjectDecisionPage(val decisions: List<ProjectDecisionResult>, val hasMore: Boolean, val nextId: String?)

data class ProjectDecisionRelation(
    val relationId: String,
    val kind: String,
    val label: String,
    val reason: String?,
    val current: Boolean,
    val outgoing: Boolean,
    val itemId: String,
    val itemKind: ProposalKind,
    val itemContent: String,
)

data class ProjectDecisionDetail(
    val decision: ProjectDecisionResult,
    val supersedes: List<ProjectDecisionLink>,
    val relations: List<ProjectDecisionRelation>,
    val evidence: List<ProjectKnowledgeEvidence>,
)

data class ProjectDecisionRevisionResult(
    val revision: Long,
    val content: String,
    val changedBy: String?,
    val changedAt: Instant,
)
