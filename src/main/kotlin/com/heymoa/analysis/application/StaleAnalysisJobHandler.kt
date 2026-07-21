package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.AnalysisJobResult
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/**
 * 정체된 분석 잡의 상태 전이를 행 락 트랜잭션에서 처리한다. 재디스패치(HTTP)는 워치독 서비스가
 * 이 트랜잭션 밖에서 수행한다(락을 네트워크 동안 잡지 않도록). 자기호출 @Transactional 무효를 피하려고
 * 상태 전이 메서드는 워치독 서비스와 별도 빈으로 분리한다.
 */
@Component
class StaleAnalysisJobHandler(private val analysisJobRepository: AnalysisJobRepository) {
    /**
     * 재디스패치할 잡을 반환한다. 락 획득 후 threshold로 다시 정체 여부를 확인하므로,
     * 다른 인스턴스가 방금 재디스패치해 신선해진 잡은 건드리지 않는다(멀티 replica 경합 안전).
     * - 종료됨(콜백 완결) 또는 락 획득 후 신선함 → null
     * - 이미 재시도했는데 여전히 정체 → FAILED 후 null
     * - 그 외 → retried 표시 후 재디스패치 대상 반환
     */
    @Transactional
    fun prepareRetry(analysisId: String, threshold: Instant): AnalysisJobResult? {
        val job = analysisJobRepository.findByIdForUpdate(analysisId) ?: return null
        if (job.isTerminal()) return null
        if (!job.updatedAt.isBefore(threshold)) return null
        if (job.retriedByWatchdog) {
            job.markFailed("WATCHDOG_TIMEOUT", "재디스패치 후에도 분석이 완료되지 않았습니다.")
            return null
        }
        job.markWatchdogRetried()
        return AnalysisJobResult.from(job)
    }
}
