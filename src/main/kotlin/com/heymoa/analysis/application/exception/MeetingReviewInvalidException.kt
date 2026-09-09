package com.heymoa.analysis.application.exception

import com.heymoa.common.domain.BaseException

class MeetingReviewInvalidException(reasons: List<String> = emptyList()) :
    BaseException(
        "검토 항목 내용 또는 근거가 유효하지 않습니다." + reasons.joinToString(", ", ": ").takeIf {
            reasons.isNotEmpty()
        }.orEmpty(),
    )
