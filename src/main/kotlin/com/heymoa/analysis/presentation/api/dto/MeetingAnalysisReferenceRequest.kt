package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.application.dto.MeetingAnalysisReference
import com.heymoa.common.presentation.api.validation.Tsid
import jakarta.validation.constraints.Min

/** 원장 명제 참조 `{proposalId, revision}`. */
data class MeetingAnalysisReferenceRequest(
    @field:Tsid(message = "REFERENCE_ID_INVALID") val proposalId: String,
    @field:Min(1, message = "REFERENCE_REVISION_INVALID") val revision: Long,
) {
    fun toReference() = MeetingAnalysisReference(proposalId, revision)
}
