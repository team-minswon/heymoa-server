package com.heymoa.agentcontext.application.dto

import com.heymoa.project.application.GetAgentTasksService
import com.heymoa.project.application.dto.RelationDirection
import com.heymoa.shared.domain.ProposalKind

data class AgentKnowledgeQuery(
    val itemIds: List<String>,
    val direction: RelationDirection = RelationDirection.BOTH,
    val kinds: List<String> = emptyList(),
    val hops: Int = 1,
    val limit: Int? = null,
    val currentOnly: Boolean = true,
    val approvalVersion: Long? = null,
    val afterRelationId: String? = null,
    val targetItemIds: Set<String> = emptySet(),
    val targetKind: ProposalKind? = null,
    val targetTasks: GetAgentTasksService.Query? = null,
    val stopOnTarget: Boolean = true,
)
