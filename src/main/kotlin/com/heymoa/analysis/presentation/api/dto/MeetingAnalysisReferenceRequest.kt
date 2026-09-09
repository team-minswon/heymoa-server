package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.heymoa.analysis.application.dto.MeetingAnalysisReference
import com.heymoa.analysis.domain.MeetingReferenceType
import com.heymoa.common.presentation.api.validation.Tsid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Min

/** 원장 명제(`proposalId`)이거나 검토 항목(`type=REVIEW`, `itemId`)이다. 두 모양을 섞으면 거절한다. */
data class MeetingAnalysisReferenceRequest(
    @field:Min(1, message = "REFERENCE_REVISION_INVALID") val revision: Long,
    @field:Tsid(message = "REFERENCE_ID_INVALID") val proposalId: String? = null,
    val type: String? = null,
    @field:Tsid(message = "REFERENCE_ID_INVALID") val itemId: String? = null,
) {
    @get:JsonIgnore
    val original get() = type == null && itemId == null && proposalId != null

    @get:JsonIgnore
    val review get() = type == MeetingReferenceType.REVIEW.name && proposalId == null && itemId != null

    @get:JsonIgnore
    val id get() = if (original) proposalId else itemId

    @JsonIgnore
    @AssertTrue(message = "REFERENCE_SHAPE_INVALID")
    fun isShapeValid() = original || review

    fun toReference() = MeetingAnalysisReference(
        if (original) MeetingReferenceType.ORIGINAL else MeetingReferenceType.REVIEW,
        requireNotNull(id),
        revision,
    )
}
