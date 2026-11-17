package com.heymoa.project.application.dto

data class TraversedKnowledgeRelation(val hop: Int, val relation: ProjectKnowledgeRelation)

data class ProjectKnowledgeRelationsResult(
    val approvalVersion: Long,
    val relations: List<TraversedKnowledgeRelation>,
    val items: List<ProjectKnowledgeItem>,
    val truncated: Boolean,
    val truncatedAtHop: Int?,
    val stopReason: KnowledgeTraversalStop = KnowledgeTraversalStop.EXHAUSTED,
    val reachedDepth: Int = 0,
    val continuations: List<KnowledgeTraversalContinuation> = emptyList(),
    val matchedItemIds: Set<String> = emptySet(),
    val relationQueries: Int = 0,
)
