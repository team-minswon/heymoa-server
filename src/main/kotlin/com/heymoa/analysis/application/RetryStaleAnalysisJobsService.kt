package com.heymoa.analysis.application

import com.heymoa.analysis.infra.ai.AnalysisProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock

/**
 * 정체된(PENDING/RUNNING인데 타임아웃 초과) 분석 잡을 감지해 1회 재디스패치하고, 재시도 후에도
 * 완결되지 않으면 FAILED로 마감한다. 브로커 없이 analysis_jobs row가 큐다. 스케줄러가 주기 호출한다.
 */
@Service
class RetryStaleAnalysisJobsService(
    private val analysisJobRepository: AnalysisJobRepository,
    private val staleAnalysisJobHandler: StaleAnalysisJobHandler,
    private val analysisDispatchHandler: AnalysisDispatchHandler,
    private val properties: AnalysisProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke() {
        val threshold = clock.instant().minus(properties.watchdog.timeout)
        val staleIds = analysisJobRepository.findStaleJobIds(threshold, properties.watchdog.batchSize)
        if (staleIds.isEmpty()) return
        log.info("정체된 분석 잡 {}건을 워치독이 처리한다.", staleIds.size)
        staleIds.forEach { id ->
            // prepareRetry(행 락 tx)에서 재확인·상태전이, 재디스패치(HTTP)는 락 밖에서.
            staleAnalysisJobHandler.prepareRetry(id, threshold)?.let { analysisDispatchHandler.dispatch(it) }
        }
    }
}
