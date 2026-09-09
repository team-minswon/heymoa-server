package com.heymoa.project.domain

import com.heymoa.project.application.exception.ProjectKnowledgeItemInvalidException
import com.heymoa.proposal.domain.ProposalKind

data class ApprovedKnowledgeItemValues(
    val content: String,
    val current: Boolean,
    val taskStatus: KnowledgeTaskStatus?,
    val assigneeText: String?,
    val dueText: String?,
    val evidenceIds: List<String>,
) {
    init {
        if (content.isBlank() || assigneeText?.isBlank() == true || dueText?.isBlank() == true ||
            evidenceIds.distinct().size != evidenceIds.size
        ) {
            throw ProjectKnowledgeItemInvalidException()
        }
    }

    fun requireKind(kind: ProposalKind) {
        if ((kind == ProposalKind.ACTION_ITEM) != (taskStatus != null)) {
            throw ProjectKnowledgeItemInvalidException()
        }
    }
}
