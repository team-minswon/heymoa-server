package com.heymoa.proposal.application.exception

import com.heymoa.common.domain.BaseException
import com.heymoa.proposal.domain.TranscriptAnalysisRejectReason

class TranscriptAnalysisApplyInvalidException(val reason: String) : BaseException(reason) {
    constructor(reason: TranscriptAnalysisRejectReason) : this(reason.name)
}
