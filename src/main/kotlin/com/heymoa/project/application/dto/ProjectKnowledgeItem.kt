package com.heymoa.project.application.dto

import com.heymoa.project.domain.KnowledgeReference
import com.heymoa.project.domain.KnowledgeTaskStatus
import com.heymoa.proposal.domain.ProposalKind
import com.querydsl.core.annotations.QueryProjection

data class ProjectKnowledgeItem(
    val reference: KnowledgeReference,
    val kind: ProposalKind,
    val content: String,
    val current: Boolean,
    val taskStatus: KnowledgeTaskStatus?,
    val assigneeText: String?,
    val dueText: String?,
    val evidence: List<String>,
) {
    @QueryProjection
    constructor(
        id: String,
        revision: Long,
        kind: ProposalKind,
        content: String,
        current: Boolean,
        taskStatus: KnowledgeTaskStatus?,
        assigneeText: String?,
        dueText: String?,
        evidence: List<String>,
    ) : this(KnowledgeReference(id, revision), kind, content, current, taskStatus, assigneeText, dueText, evidence)
}
