package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import com.heymoa.analysis.domain.MeetingAnalysisReference
import com.heymoa.analysis.domain.MeetingAnalysisRejectReason
import com.heymoa.analysis.domain.MeetingReferenceType
import com.heymoa.common.domain.reject
import io.hypersistence.tsid.TSID

/** 원장 명제(`proposalId`)이거나 검토 항목(`type=REVIEW`, `itemId`)이다. 두 모양을 섞으면 거절한다. */
data class MeetingAnalysisReferenceRequest(
    val revision: Long,
    val proposalId: String? = null,
    val type: String? = null,
    val itemId: String? = null,
) {
    private val original = type == null && itemId == null && proposalId != null
    private val review = type == MeetingReferenceType.REVIEW.name && proposalId == null && itemId != null

    init {
        reject(
            MeetingAnalysisRejectReason.REFERENCE_SHAPE_INVALID to !(original || review),
            MeetingAnalysisRejectReason.REFERENCE_ID_INVALID to
                ((proposalId ?: itemId)?.let { !TSID.isValid(it) } == true),
            MeetingAnalysisRejectReason.REFERENCE_REVISION_INVALID to (revision <= 0),
        ) { MeetingAnalysisResultInvalidException(it) }
    }

    fun toReference() = if (original) {
        MeetingAnalysisReference(MeetingReferenceType.ORIGINAL, requireNotNull(proposalId), revision)
    } else {
        MeetingAnalysisReference(MeetingReferenceType.REVIEW, requireNotNull(itemId), revision)
    }
}
