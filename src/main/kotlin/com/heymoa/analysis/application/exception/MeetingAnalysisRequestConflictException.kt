package com.heymoa.analysis.application.exception

import com.heymoa.common.domain.BaseException

class MeetingAnalysisRequestConflictException(reasons: List<String> = emptyList()) :
    BaseException(
        "저장된 분석 요청 또는 결과와 일치하지 않습니다." + reasons.joinToString(", ", ": ").takeIf {
            reasons.isNotEmpty()
        }.orEmpty(),
    )
