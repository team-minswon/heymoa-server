package com.heymoa.contextclassification.presentation.api.dto

import com.heymoa.contextclassification.application.dto.ProposalCitationProjection
import com.heymoa.contextclassification.domain.ContextEvidenceRole

data class ProposalCitationResponse(
    val segmentId: String,
    val sequence: Long,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val text: String,
    val role: ContextEvidenceRole,
) {
    companion object {
        fun from(projection: ProposalCitationProjection) = ProposalCitationResponse(
            segmentId = projection.segmentId,
            sequence = projection.sequence,
            startedAtMs = projection.startedAtMs,
            endedAtMs = projection.endedAtMs,
            text = projection.text,
            role = projection.role,
        )
    }
}
