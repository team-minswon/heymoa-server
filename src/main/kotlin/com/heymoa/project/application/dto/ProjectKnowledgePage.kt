package com.heymoa.project.application.dto

data class ProjectKnowledgePage<T>(val items: List<T>, val hasMore: Boolean, val nextAfterId: String?)

data class ProjectKnowledgeListResult(val approvalVersion: Long, val page: ProjectKnowledgePage<ProjectKnowledgeItem>)

data class ProjectKnowledgeDetailResult(
    val approvalVersion: Long,
    val item: ProjectKnowledgeItem,
    val relations: ProjectKnowledgePage<ProjectKnowledgeRelation>?,
    val evidence: ProjectKnowledgePage<ProjectKnowledgeEvidence>?,
)
