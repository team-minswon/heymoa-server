package com.heymoa.analysis.presentation.scheduler

import com.heymoa.analysis.application.RecordExpiredAnalysisRequestsHandler
import com.heymoa.analysis.application.RecoverUnrequestedMeetingAnalysisHandler
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * 1분마다 12분 한도를 넘긴 분석 요청에 만료 시각을 적는다. 만료가 사용자에게 보이는 시점은 이것과 무관하다(읽는 시점 계산).
 * 같은 주기에 요청 없이 종료된 회의도 본다 — 계기를 잃은 자동 요청 복구와 입력 준비 시한 초과 알림(APP-1482).
 */
@Component
class AnalysisRequestExpiryScheduler(
    private val expiry: RecordExpiredAnalysisRequestsHandler,
    private val unrequested: RecoverUnrequestedMeetingAnalysisHandler,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 같은 실패가 매 분 이어지면 유형이 바뀔 때만 적는다. 다음 주기에 다시 집으므로 WARN 이다. */
    @Volatile
    private var lastFailure: String? = null

    @Volatile
    private var lastSweepFailure: String? = null

    @Scheduled(fixedDelayString = "PT1M")
    fun run() {
        runCatching { expiry.record(clock.instant()) }
            .onSuccess { lastFailure = null }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastFailure) log.warn("분석 요청 만료 기록 실패: exception={}", type)
                lastFailure = type
            }
        runCatching { unrequested.sweep(clock.instant()) }
            .onSuccess { lastSweepFailure = null }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastSweepFailure) log.warn("요청 없는 종료 회의 점검 실패: exception={}", type)
                lastSweepFailure = type
            }
    }
}
