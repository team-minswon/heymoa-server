package com.heymoa.analysis.application

import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
class AnalysisJobStatusHandler(private val analysisJobRepository: AnalysisJobRepository) {
    @Transactional
    fun markRunning(analysisId: String) {
        analysisJobRepository.findByIdForUpdate(analysisId)?.markRunning()
    }

    /**
     * 재시도해도 소용없는 실패를 그 자리에서 마감한다. 워치독을 기다리면 20분(재디스패치 10분 +
     * 타임아웃 10분)이 지나고, 그때 남는 사유는 진짜 원인이 아니라 WATCHDOG_TIMEOUT이다.
     *
     * code는 heymoa-ai가 준 값이라 길이를 우리가 정하지 못한다. `error_code` 컬럼이 50자라
     * 여기서 자른다 — 안 자르면 flush에서 터져 FAILED 전이 자체가 유실된다.
     */
    @Transactional
    fun markFailed(analysisId: String, code: String, message: String) {
        analysisJobRepository.findByIdForUpdate(analysisId)
            ?.markFailed(code.take(ERROR_CODE_MAX_LENGTH), message)
    }

    companion object {
        /** `analysis_jobs.error_code` 컬럼 폭과 맞춘다. */
        private const val ERROR_CODE_MAX_LENGTH = 50
    }
}
