package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.application.dto.MeetingAnalysisReference
import jakarta.validation.constraints.Min

/** 원장 명제 참조 `{proposalId, revision}`. */
data class MeetingAnalysisReferenceRequest(val proposalId: String, @field:Min(1) val revision: Long) {
    fun toReference() = MeetingAnalysisReference(proposalId, revision)
}
