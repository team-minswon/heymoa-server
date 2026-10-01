package com.heymoa.project.application.dto

import com.heymoa.proposal.domain.ProposalKind

data class ProjectKnowledgeListQuery(
    val approvalVersion: Long? = null,
    val afterItemId: String? = null,
    val limit: Int = 50,
    val currentOnly: Boolean = true,
    val kind: ProposalKind? = null,
)

data class ProjectKnowledgeDetailQuery(
    val approvalVersion: Long? = null,
    val afterRelationId: String? = null,
    val afterEvidenceId: String? = null,
    val relationLimit: Int = 50,
    val evidenceLimit: Int = 50,
)

data class ProjectKnowledgeRelationsQuery(
    val approvalVersion: Long?,
    val itemIds: List<String>,
    val direction: RelationDirection,
    val kinds: List<String>,
    val hops: Int,
    val limit: Int,
    val currentOnly: Boolean,
)
