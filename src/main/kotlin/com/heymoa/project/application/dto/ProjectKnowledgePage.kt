package com.heymoa.project.application.dto

data class ProjectKnowledgePage<T>(val items: List<T>, val hasMore: Boolean, val nextAfterId: String?)

data class ProjectKnowledgeListResult(
    val approvalVersion: Long,
    val page: ProjectKnowledgePage<ProjectKnowledgeSnapshot.Item>,
)

data class ProjectKnowledgeDetailResult(
    val approvalVersion: Long,
    val item: ProjectKnowledgeSnapshot.Item,
    val relations: ProjectKnowledgePage<ProjectKnowledgeSnapshot.Relation>?,
    val evidence: ProjectKnowledgePage<ProjectKnowledgeSnapshot.Evidence>?,
)
