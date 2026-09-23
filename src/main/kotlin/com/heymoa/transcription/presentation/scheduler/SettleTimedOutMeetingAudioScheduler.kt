package com.heymoa.transcription.presentation.scheduler

import com.heymoa.transcription.application.SettleTimedOutMeetingAudioHandler
import com.heymoa.transcription.application.TranscriptionSessionRepository
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration

/** 종료된 스트림의 마지막 오디오 봉인이 누락되면 2분 뒤 후속 분석을 재개한다. */
@Component
class SettleTimedOutMeetingAudioScheduler(
    private val sessions: TranscriptionSessionRepository,
    private val settle: SettleTimedOutMeetingAudioHandler,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Scheduled(fixedDelayString = "PT1M")
    fun run() {
        val deadline = clock.instant().minus(MAX_FINALIZATION_WAIT)
        sessions.findUnsealedMeetingEndedBefore(deadline).forEach { ref ->
            runCatching { settle.settle(ref.noteId, ref.sessionId, deadline) }
                .onFailure { log.error("종료 세션 오디오 정산 실패: sessionId={}", ref.sessionId, it) }
        }
    }

    private companion object {
        val MAX_FINALIZATION_WAIT: Duration = Duration.ofMinutes(2)
    }
}
