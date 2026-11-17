package com.heymoa.project.application.dto

import com.heymoa.analysis.application.dto.ResolvedAssignee
import com.heymoa.shared.domain.KnowledgeReference
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.ProposalKind
import java.time.LocalDate

data class ProjectKnowledgeItem(
    val reference: KnowledgeReference,
    val kind: ProposalKind,
    val content: String,
    val current: Boolean,
    val taskStatus: KnowledgeTaskStatus?,
    val assignee: ResolvedAssignee?,
    val due: LocalDate?,
    val evidence: List<String>,
)
