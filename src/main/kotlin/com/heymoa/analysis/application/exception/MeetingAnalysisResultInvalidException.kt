package com.heymoa.analysis.application.exception

import com.heymoa.common.domain.BaseException

class MeetingAnalysisResultInvalidException(reasons: List<String> = emptyList()) :
    BaseException(
        "분석 결과의 형식 또는 원본 참조가 유효하지 않습니다." + reasons.joinToString(", ", ": ").takeIf {
            reasons.isNotEmpty()
        }.orEmpty(),
    )
