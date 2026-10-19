package com.heymoa.agentcontext.presentation.api.dto

import com.heymoa.agentcontext.application.dto.AgentKnowledgeCandidatesResult
import com.heymoa.project.presentation.api.dto.TraversedItemResponse

data class AgentKnowledgeCandidatesResponse(
    val approvalVersion: Long,
    val items: List<TraversedItemResponse>,
    val nextCandidateIndex: Int?,
    val examinedThroughCandidateIndex: Int,
    val batchExhausted: Boolean,
) {
    companion object {
        fun from(result: AgentKnowledgeCandidatesResult) = with(result.page) {
            AgentKnowledgeCandidatesResponse(
                result.approvalVersion,
                items.map(TraversedItemResponse::from),
                nextCandidateIndex,
                examinedThroughCandidateIndex,
                batchExhausted,
            )
        }
    }
}
