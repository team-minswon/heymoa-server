package com.heymoa.contextclassification.application.dto

import com.heymoa.contextclassification.domain.ContextEvidenceRole

data class ProposalCitationProjection(
    val segmentId: String,
    val sequence: Long,
    val role: ContextEvidenceRole,
    val text: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val metadata: String,
)
