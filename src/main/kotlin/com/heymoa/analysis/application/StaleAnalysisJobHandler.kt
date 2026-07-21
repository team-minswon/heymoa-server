package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AnalysisJobResult
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/**
 * 정체된 분석 잡의 상태 전이를 행 락 트랜잭션에서 처리한다. 재디스패치(HTTP)는 [AnalysisWatchdog]가
 * 이 트랜잭션 밖에서 수행한다(락을 네트워크 동안 잡지 않도록). 자기호출 @Transactional 무효를 피하려고
 * 상태 전이 메서드는 워치독과 별도 빈으로 분리한다.
 */
@Component
class StaleAnalysisJobHandler(private val analysisJobRepository: AnalysisJobRepository) {
    /** 재디스패치할 잡을 반환한다. 이미 종료됐으면(콜백 완결) null, 이미 재시도한 잡이면 FAILED 처리 후 null. */
    @Transactional
    fun prepareRetry(analysisId: String): AnalysisJobResult? {
        val job = analysisJobRepository.findByIdForUpdate(analysisId) ?: return null
        if (job.isTerminal()) return null
        if (job.retriedByWatchdog) {
            job.markFailed("WATCHDOG_TIMEOUT", "재디스패치 후에도 분석이 완료되지 않았습니다.")
            return null
        }
        job.markWatchdogRetried()
        return AnalysisJobResult.from(job)
    }

    /** 재디스패치 HTTP 자체가 실패한 경우 FAILED로 마감한다. */
    @Transactional
    fun markTimedOut(analysisId: String) {
        val job = analysisJobRepository.findByIdForUpdate(analysisId) ?: return
        if (!job.isTerminal()) {
            job.markFailed("WATCHDOG_DISPATCH_FAILED", "재디스패치에 실패했습니다.")
        }
    }
}
