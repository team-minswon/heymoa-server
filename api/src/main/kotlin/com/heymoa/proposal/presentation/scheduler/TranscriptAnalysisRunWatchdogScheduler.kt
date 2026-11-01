package com.heymoa.proposal.presentation.scheduler

import com.heymoa.proposal.application.RejectAbandonedTranscriptAnalysisRunsService
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 1분마다 접수만 되고 종결되지 않은 run 을 거절로 닫는다. */
@Component
class TranscriptAnalysisRunWatchdogScheduler(
    private val rejectAbandoned: RejectAbandonedTranscriptAnalysisRunsService,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 같은 실패가 매 분 이어지면 유형이 바뀔 때만 적는다. 다음 주기에 다시 집으므로 WARN 이다. */
    @Volatile
    private var lastFailure: String? = null

    @Scheduled(fixedDelayString = "PT1M")
    fun run() {
        runCatching { rejectAbandoned() }
            .onSuccess { count ->
                lastFailure = null
                if (count > 0) log.info("버려진 전사 분석 run 정리 완료: count={}", count)
            }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastFailure) log.warn("버려진 전사 분석 run 정리 실패: exception={}", type)
                lastFailure = type
            }
    }
}
