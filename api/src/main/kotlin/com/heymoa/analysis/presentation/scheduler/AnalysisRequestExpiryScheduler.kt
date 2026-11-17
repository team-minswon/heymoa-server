package com.heymoa.analysis.presentation.scheduler

import com.heymoa.analysis.application.RecordExpiredAnalysisRequestsHandler
import com.heymoa.analysis.application.RecoverUnrequestedMeetingAnalysisHandler
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock

@Component
class AnalysisRequestExpiryScheduler(
    private val expiry: RecordExpiredAnalysisRequestsHandler,
    private val unrequested: RecoverUnrequestedMeetingAnalysisHandler,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Volatile
    private var lastFailure: String? = null

    @Volatile
    private var lastSweepFailure: String? = null

    @Scheduled(fixedDelayString = "PT1M")
    fun run() {
        runCatching { expiry.record(clock.instant()) }
            .onSuccess { lastFailure = null }
            .onFailure { if (it is Error) throw it }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastFailure) log.warn("분석 요청 만료 기록 실패: exception={}", type)
                lastFailure = type
            }
        runCatching { unrequested.sweep(clock.instant()) }
            .onSuccess { lastSweepFailure = null }
            .onFailure { if (it is Error) throw it }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastSweepFailure) log.warn("요청 없는 종료 회의 점검 실패: exception={}", type)
                lastSweepFailure = type
            }
    }
}
