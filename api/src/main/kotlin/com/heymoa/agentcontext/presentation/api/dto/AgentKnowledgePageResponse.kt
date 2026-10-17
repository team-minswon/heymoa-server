package com.heymoa.agentcontext.presentation.api.dto

import com.heymoa.project.application.dto.ProjectKnowledgeListResult
import com.heymoa.project.presentation.api.dto.TraversedItemResponse

data class AgentKnowledgePageResponse(
    val approvalVersion: Long,
    val items: List<TraversedItemResponse>,
    val hasMore: Boolean,
    val nextItemId: String?,
) {
    companion object {
        fun from(result: ProjectKnowledgeListResult) = AgentKnowledgePageResponse(
            result.approvalVersion,
            result.page.items.map(TraversedItemResponse::from),
            result.page.hasMore,
            result.page.nextAfterId,
        )
    }
}
