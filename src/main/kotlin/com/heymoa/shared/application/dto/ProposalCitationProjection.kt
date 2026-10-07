package com.heymoa.shared.application.dto

import com.heymoa.shared.domain.CitationRole

data class ProposalCitationProjection(
    val segmentId: String,
    val sequence: Long,
    val role: CitationRole,
    val text: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val metadata: String,
)
