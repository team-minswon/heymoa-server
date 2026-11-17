package com.heymoa.transcription.presentation.scheduler

import com.heymoa.shared.application.LogContext
import com.heymoa.shared.application.withLogContext
import com.heymoa.transcription.application.SettleTimedOutMeetingAudioHandler
import com.heymoa.transcription.application.TranscriptionSessionRepository
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration

@Component
class SettleTimedOutMeetingAudioScheduler(
    private val sessions: TranscriptionSessionRepository,
    private val settle: SettleTimedOutMeetingAudioHandler,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Volatile
    private var lastFailure: String? = null

    @Scheduled(fixedDelayString = "PT1M")
    fun run() {
        val deadline = clock.instant().minus(MAX_FINALIZATION_WAIT)
        var failed = false
        sessions.findUnsealedClosedBefore(deadline).forEach { ref ->
            runCatching {
                withLogContext(LogContext.NOTE_ID to ref.noteId) { settle.settle(ref.noteId, ref.sessionId, deadline) }
            }
                .onFailure { if (it is Error) throw it }
                .onFailure {
                    failed = true
                    val type = it.javaClass.simpleName
                    if (type !=
                        lastFailure
                    ) {
                        log.warn("종료 세션 오디오 정산 실패: sessionId={}, exception={}", ref.sessionId, type)
                    }
                    lastFailure = type
                }
        }
        if (!failed) lastFailure = null
    }

    private companion object {
        val MAX_FINALIZATION_WAIT: Duration = Duration.ofMinutes(2)
    }
}
