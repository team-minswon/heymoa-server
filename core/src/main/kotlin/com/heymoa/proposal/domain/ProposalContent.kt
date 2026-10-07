package com.heymoa.proposal.domain

import com.heymoa.proposal.application.exception.TranscriptAnalysisApplyInvalidException
import java.text.Normalizer

object ProposalContent {
    fun normalize(content: String): String {
        val normalized = Normalizer.normalize(content, Normalizer.Form.NFC)
        if (normalized.isEmpty()) {
            throw TranscriptAnalysisApplyInvalidException(
                TranscriptAnalysisRejectReason.CONTENT_EMPTY,
            )
        }
        if (normalized.codePointCount(0, normalized.length) > MAX_CODE_POINTS) {
            throw TranscriptAnalysisApplyInvalidException(TranscriptAnalysisRejectReason.CONTENT_LENGTH_EXCEEDED)
        }
        return normalized
    }

    /** `proposals.content VARCHAR(500)`과 같은 값입니다. */
    const val MAX_CODE_POINTS = 500
}
