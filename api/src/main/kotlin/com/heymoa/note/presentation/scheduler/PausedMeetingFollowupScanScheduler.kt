package com.heymoa.note.presentation.scheduler

import com.heymoa.note.application.ScanPausedMeetingFollowupsService
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class PausedMeetingFollowupScanScheduler(private val scan: ScanPausedMeetingFollowupsService) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Volatile
    private var lastFailure: String? = null

    @Scheduled(fixedDelayString = "\${meeting-followup.scan-interval}")
    fun run() {
        runCatching { scan() }
            .onSuccess { lastFailure = null }
            .onFailure { if (it is Error) throw it }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastFailure) log.warn("중지 회의 후속 행 스캔 실패: exception={}", type)
                lastFailure = type
            }
    }
}
