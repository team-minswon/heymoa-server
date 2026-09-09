package com.heymoa.analysis.application.exception

import com.heymoa.analysis.domain.MeetingAnalysisRejectReason
import com.heymoa.common.domain.BaseException

class MeetingAnalysisResultInvalidException(val reasons: List<MeetingAnalysisRejectReason>) :
    BaseException(reasons.joinToString(",") { it.name }) {
    constructor(reason: MeetingAnalysisRejectReason) : this(listOf(reason))
}
