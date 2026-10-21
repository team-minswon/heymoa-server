package com.heymoa.note.presentation.scheduler

import com.heymoa.note.application.ScanPausedMeetingFollowupsService
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** 중지 회의 후속 행 스캔을 주기 실행한다. 켜짐은 서비스가 틱마다 DB 플래그로 판단한다. */
@Component
class PausedMeetingFollowupScanScheduler(private val scan: ScanPausedMeetingFollowupsService) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 같은 실패가 매 분 이어지면 유형이 바뀔 때만 적는다. 다음 틱에 다시 읽으므로 WARN 이다. */
    @Volatile
    private var lastFailure: String? = null

    @Scheduled(fixedDelayString = "\${meeting-followup.scan-interval}")
    fun run() {
        runCatching { scan() }
            .onSuccess { lastFailure = null }
            .onFailure {
                val type = it.javaClass.simpleName
                if (type != lastFailure) log.warn("중지 회의 후속 행 스캔 실패: exception={}", type)
                lastFailure = type
            }
    }
}
