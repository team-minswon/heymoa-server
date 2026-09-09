package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import com.heymoa.analysis.domain.MeetingAnalysisReference
import com.heymoa.analysis.domain.MeetingReferenceType

data class MeetingAnalysisReferenceRequest(
    val revision: Long,
    val proposalId: String? = null,
    val type: String? = null,
    val itemId: String? = null,
) {
    fun toReference(): MeetingAnalysisReference = when {
        type == null && itemId == null && proposalId != null ->
            MeetingAnalysisReference(MeetingReferenceType.ORIGINAL, proposalId, revision)

        type == MeetingReferenceType.REVIEW.name && proposalId == null && itemId != null ->
            MeetingAnalysisReference(MeetingReferenceType.REVIEW, itemId, revision)

        else -> throw MeetingAnalysisResultInvalidException()
    }
}
