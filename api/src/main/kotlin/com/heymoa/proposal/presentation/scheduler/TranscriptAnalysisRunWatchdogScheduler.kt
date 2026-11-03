package com.heymoa.proposal.presentation.scheduler

import com.heymoa.proposal.application.RejectAbandonedTranscriptAnalysisRunsService
import com.heymoa.shared.infra.AnalysisProperties
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant

/** 1분마다 접수만 되고 종결되지 않은 run 을 거절로 닫는다. */
@Component
class TranscriptAnalysisRunWatchdogScheduler(
    private val rejectAbandoned: RejectAbandonedTranscriptAnalysisRunsService,
    private val clock: Clock,
    private val properties: AnalysisProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 같은 실패의 WARN은 억제하고, 장기 실패의 ERROR는 회복 전 한 번만 남깁니다. */
    @Volatile
    private var lastFailure: String? = null
    private var failedSince: Instant? = null
    private var failureAlerted = false

    @Scheduled(fixedDelayString = "PT1M")
    fun run() {
        runCatching { rejectAbandoned() }
            .onSuccess { count ->
                lastFailure = null
                failedSince = null
                failureAlerted = false
                if (count > 0) log.info("버려진 전사 분석 run 정리 완료: count={}", count)
            }
            .onFailure {
                val type = it.javaClass.simpleName
                val now = clock.instant()
                val since = failedSince ?: now.also { failedSince = it }
                if (type != lastFailure) log.warn("버려진 전사 분석 run 정리 실패: exception={}", type)
                lastFailure = type
                if (!failureAlerted && !now.isBefore(since.plus(properties.runWatchdogFailureAlertAfter))) {
                    log.error(
                        "버려진 전사 분석 run 정리 장기 실패: exception={}, elapsedSeconds={}",
                        type,
                        Duration.between(since, now).seconds,
                    )
                    failureAlerted = true
                }
            }
    }
}
