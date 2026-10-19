package com.heymoa.agentcontext.presentation.api.dto

import com.heymoa.project.application.dto.KnowledgeTraversalStop
import com.heymoa.project.application.dto.ProjectKnowledgeRelationsResult
import com.heymoa.project.presentation.api.dto.TraversedItemResponse
import com.heymoa.project.presentation.api.dto.TraversedRelationResponse

data class AgentKnowledgeRelationsResponse(
    val approvalVersion: Long,
    val relations: List<TraversedRelationResponse>,
    val items: List<TraversedItemResponse>,
    val matchedItemIds: Set<String>,
    val reachedDepth: Int,
    val stopReason: KnowledgeTraversalStop,
    val truncated: Boolean,
    val continuations: List<Continuation>,
    val relationQueries: Int,
) {
    data class Continuation(
        val itemIds: List<String>,
        val afterRelationId: String?,
        val remainingHops: Int,
        val hopOffset: Int,
    )

    companion object {
        fun from(result: ProjectKnowledgeRelationsResult) = AgentKnowledgeRelationsResponse(
            result.approvalVersion,
            result.relations.map(TraversedRelationResponse::from), result.items.map(TraversedItemResponse::from),
            result.matchedItemIds, result.reachedDepth, result.stopReason, result.truncated,
            result.continuations.map { Continuation(it.itemIds, it.afterRelationId, it.remainingHops, it.hopOffset) },
            result.relationQueries,
        )
    }
}
