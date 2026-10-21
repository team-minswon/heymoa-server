package com.heymoa.analysis.presentation.scheduler

import com.heymoa.analysis.application.AutoEndPausedMeetingService
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 중지 회의 자동 종료를 주기 실행한다. 실행 여부는 서비스가 틱마다 DB 플래그(`auto_end_execute`)로 판단한다. */
@Component
class AutoEndPausedMeetingScheduler(private val autoEnd: AutoEndPausedMeetingService) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 같은 실패가 매 분 이어지면 유형이 바뀔 때만 적는다. 다음 틱에 다시 읽으므로 WARN 이다. */
    @Volatile
    private var lastFailure: String? = null

    @Scheduled(fixedDelayString = "\${meeting-followup.auto-end-interval}")
    fun run() {
        runCatching { autoEnd() }
            .onSuccess { lastFailure = null }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastFailure) log.warn("회의 자동 종료 틱 실패: exception={}", type)
                lastFailure = type
            }
    }
}
