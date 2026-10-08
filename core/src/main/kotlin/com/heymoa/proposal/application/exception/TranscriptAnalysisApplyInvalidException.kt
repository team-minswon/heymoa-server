package com.heymoa.proposal.application.exception

import com.heymoa.proposal.domain.TranscriptAnalysisRejectReason
import com.heymoa.shared.domain.BaseException

class TranscriptAnalysisApplyInvalidException(val reason: String) : BaseException(reason) {
    constructor(reason: TranscriptAnalysisRejectReason) : this(reason.name)
}
