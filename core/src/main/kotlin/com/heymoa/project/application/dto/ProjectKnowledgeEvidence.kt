package com.heymoa.project.application.dto

import com.heymoa.proposal.domain.ProposalKey

data class ProjectKnowledgeEvidence(
    val id: String,
    val noteId: String,
    val segmentId: String,
    val text: String,
    val originalProposalRef: ProposalKey?,
    val atMs: Long? = null,
)
