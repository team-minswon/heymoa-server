package com.heymoa.contextclassification.application.dto

import com.heymoa.contextclassification.domain.ContextEvidenceRole

data class AnalysisCandidateEvidenceLink(val segmentId: String, val sequence: Long, val role: ContextEvidenceRole)
