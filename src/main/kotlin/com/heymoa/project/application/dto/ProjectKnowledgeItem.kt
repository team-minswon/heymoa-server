package com.heymoa.project.application.dto

import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.proposal.domain.ProposalKind

data class ProjectKnowledgeItem(
    val reference: KnowledgeReference,
    val kind: ProposalKind,
    val content: String,
    val current: Boolean,
    val taskStatus: KnowledgeTaskStatus?,
    val assigneeText: String?,
    val dueText: String?,
    val evidence: List<String>,
)
