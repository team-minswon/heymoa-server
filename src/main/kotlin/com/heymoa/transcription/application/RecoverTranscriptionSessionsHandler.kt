package com.heymoa.transcription.application

import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import org.slf4j.LoggerFactory
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Component
class RecoverTranscriptionSessionsHandler(
    private val sessionRepository: TranscriptionSessionRepository,
    private val clock: Clock,
) : ApplicationRunner {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    override fun run(args: ApplicationArguments) {
        val now = clock.instant()
        val openSessions = sessionRepository.findAllOpenForUpdate()
        openSessions.forEach {
            it.interrupt(TranscriptionSessionEndReason.INTERNAL_ERROR, now)
        }
        if (openSessions.isNotEmpty()) {
            log.warn(
                "서버 시작 시 미종료 전사 세션 복구: count={}, reason={}",
                openSessions.size,
                TranscriptionSessionEndReason.INTERNAL_ERROR,
            )
            log.debug("복구한 미종료 전사 세션: sessionIds={}", openSessions.mapNotNull { it.id })
        }
    }
}
