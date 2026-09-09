package com.heymoa.project.application.dto

import com.heymoa.proposal.domain.ProposalKey
import com.querydsl.core.annotations.QueryProjection

data class ProjectKnowledgeEvidence @QueryProjection constructor(
    val id: String,
    val noteId: String,
    val segmentId: String,
    val text: String,
    val originalProposalRef: ProposalKey?,
)
