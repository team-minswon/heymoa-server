package com.heymoa.analysis.presentation.scheduler

import com.heymoa.analysis.application.AutoEndPausedMeetingService
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class AutoEndPausedMeetingScheduler(private val autoEnd: AutoEndPausedMeetingService) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Volatile
    private var lastFailure: String? = null

    @Scheduled(fixedDelayString = "\${meeting-followup.auto-end-interval}")
    fun run() {
        runCatching { autoEnd() }
            .onSuccess { lastFailure = null }
            .onFailure { if (it is Error) throw it }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastFailure) log.warn("회의 자동 종료 틱 실패: exception={}", type)
                lastFailure = type
            }
    }
}
