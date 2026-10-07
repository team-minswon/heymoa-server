package com.heymoa.analysis.application.exception

import com.heymoa.analysis.domain.MeetingReviewRejectReason
import com.heymoa.shared.domain.BaseException

class MeetingReviewInvalidException(val reasons: List<MeetingReviewRejectReason>) :
    BaseException(reasons.joinToString(",") { it.name }) {
    constructor(reason: MeetingReviewRejectReason) : this(listOf(reason))
}
