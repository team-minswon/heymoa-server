package com.heymoa.analysis.presentation.scheduler

import com.heymoa.analysis.application.RecordExpiredAnalysisRequestsHandler
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock

/** 1분마다 12분 한도를 넘긴 분석 요청에 만료 시각을 적는다. 만료가 사용자에게 보이는 시점은 이것과 무관하다(읽는 시점 계산). */
@Component
class AnalysisRequestExpiryScheduler(
    private val expiry: RecordExpiredAnalysisRequestsHandler,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 같은 실패가 매 분 이어지면 유형이 바뀔 때만 적는다. 다음 주기에 다시 집으므로 WARN 이다. */
    @Volatile
    private var lastFailure: String? = null

    @Scheduled(fixedDelayString = "PT1M")
    fun run() {
        runCatching { expiry.record(clock.instant()) }
            .onSuccess { lastFailure = null }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastFailure) log.warn("분석 요청 만료 기록 실패: exception={}", type)
                lastFailure = type
            }
    }
}
