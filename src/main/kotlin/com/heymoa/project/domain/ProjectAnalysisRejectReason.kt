package com.heymoa.project.domain

/**
 * 프로젝트 분석 결과를 거절하는, 서버가 기대는 불변식. 모양이 깨진 것은 사유 없이 필드 경로로 남는다
 * ([com.heymoa.shared.application.exception.AiResultInvalidException]).
 */
enum class ProjectAnalysisRejectReason {
    NOT_TERMINAL,
    RESULT_MISSING,
    SOURCE_OUT_OF_SCOPE,
}
