package com.heymoa.analysis.infra

import com.heymoa.analysis.application.RetryStaleAnalysisJobsService
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 정체 분석 잡 재시도 유스케이스를 주기 실행하는 인프라 어댑터. */
@Component
@ConditionalOnProperty(prefix = "analysis.watchdog", name = ["enabled"], havingValue = "true", matchIfMissing = true)
class AnalysisWatchdogScheduler(private val retryStaleAnalysisJobsService: RetryStaleAnalysisJobsService) {
    @Scheduled(fixedDelayString = "\${analysis.watchdog.interval:PT1M}")
    fun run() {
        retryStaleAnalysisJobsService()
    }
}
