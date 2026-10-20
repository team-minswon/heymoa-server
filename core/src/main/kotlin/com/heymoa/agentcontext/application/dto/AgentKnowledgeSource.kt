package com.heymoa.agentcontext.application.dto

import com.heymoa.analysis.application.dto.KnowledgeNodeOrigin
import com.heymoa.project.application.dto.ProjectKnowledgeEvidence
import com.heymoa.project.application.dto.ProjectKnowledgeItem
import com.heymoa.project.application.dto.ProjectKnowledgePage
import com.heymoa.project.application.dto.ProjectKnowledgeRelation

data class AgentKnowledgeSource(
    val approvalVersion: Long,
    val item: ProjectKnowledgeItem,
    val relations: ProjectKnowledgePage<ProjectKnowledgeRelation>,
    val evidence: ProjectKnowledgePage<ProjectKnowledgeEvidence>,
    val origins: ProjectKnowledgePage<KnowledgeNodeOrigin>,
    val speakers: Map<String, AgentSpeaker>,
)

data class AgentKnowledgeSourceQuery(
    val revision: Long? = null,
    val approvalVersion: Long? = null,
    val afterRelationId: String? = null,
    val relationLimit: Int? = null,
    val afterEvidenceId: String? = null,
    val evidenceLimit: Int? = null,
    val afterSourceItemId: String? = null,
    val sourceLimit: Int? = null,
)
