package com.heymoa.agentcontext.presentation.api.dto

import com.heymoa.agentcontext.application.dto.AgentKnowledgeSourceQuery

data class AgentKnowledgeSourceRequest(
    val revision: Long? = null,
    val approvalVersion: Long? = null,
    val afterRelationId: String? = null,
    val relationLimit: Int? = null,
    val afterEvidenceId: String? = null,
    val evidenceLimit: Int? = null,
    val afterSourceItemId: String? = null,
    val sourceLimit: Int? = null,
) {
    fun toQuery() = AgentKnowledgeSourceQuery(
        revision,
        approvalVersion,
        afterRelationId,
        relationLimit,
        afterEvidenceId,
        evidenceLimit,
        afterSourceItemId,
        sourceLimit,
    )
}
