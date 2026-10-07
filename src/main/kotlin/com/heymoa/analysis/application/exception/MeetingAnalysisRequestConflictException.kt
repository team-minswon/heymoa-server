package com.heymoa.analysis.application.exception

import com.heymoa.analysis.domain.MeetingAnalysisConflictReason
import com.heymoa.shared.domain.BaseException

class MeetingAnalysisRequestConflictException(val reasons: List<MeetingAnalysisConflictReason>) :
    BaseException(reasons.joinToString(",") { it.name }) {
    constructor(reason: MeetingAnalysisConflictReason) : this(listOf(reason))
}
