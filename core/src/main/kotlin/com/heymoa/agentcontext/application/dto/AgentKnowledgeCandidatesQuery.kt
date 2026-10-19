package com.heymoa.agentcontext.application.dto

import com.heymoa.project.application.GetAgentTasksService
import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.heymoa.shared.domain.KnowledgeReference
import com.heymoa.shared.domain.ProposalKind

data class AgentKnowledgeCandidatesQuery(
    val references: List<KnowledgeReference>,
    val afterIndex: Int,
    val limit: Int?,
    val currentOnly: Boolean,
    val kind: ProposalKind?,
    val approvalVersion: Long?,
    val taskFilter: GetAgentTasksService.Query?,
)

data class AgentKnowledgeCandidatesResult(val approvalVersion: Long, val page: AgentCandidates<ProjectKnowledgeItem>)
