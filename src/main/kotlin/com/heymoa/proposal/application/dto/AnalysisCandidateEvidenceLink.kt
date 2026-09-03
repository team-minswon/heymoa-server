package com.heymoa.proposal.application.dto

import com.heymoa.proposal.domain.CitationRole

data class AnalysisCandidateEvidenceLink(val segmentId: String, val sequence: Long, val role: CitationRole)
