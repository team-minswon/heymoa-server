package com.heymoa.proposal.application

import com.heymoa.proposal.application.exception.TranscriptAnalysisApplyInvalidException
import com.heymoa.proposal.domain.TranscriptAnalysisRejectReason
import org.springframework.stereotype.Component
import java.text.Normalizer

@Component
class ProposalContentValidator {
    operator fun invoke(content: String): String {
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

    companion object {
        /** `proposals.content VARCHAR(500)` 과 같은 값. */
        const val MAX_CODE_POINTS = 500
    }
}
