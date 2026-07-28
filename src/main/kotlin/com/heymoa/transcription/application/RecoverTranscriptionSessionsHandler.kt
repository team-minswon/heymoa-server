package com.heymoa.transcription.application

import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import org.slf4j.LoggerFactory
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Component
class RecoverTranscriptionSessionsHandler(
    private val sessionRepository: TranscriptionSessionRepository,
    private val clock: Clock,
    private val eventPublisher: ApplicationEventPublisher,
) : ApplicationRunner {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    override fun run(args: ApplicationArguments) {
        val now = clock.instant()
        val openSessions = sessionRepository.findAllOpenForUpdate()
        openSessions.forEach {
            val wasActive = it.status == TranscriptionSessionStatus.ACTIVE
            it.interrupt(TranscriptionSessionEndReason.INTERNAL_ERROR, now)
            if (wasActive) {
                eventPublisher.publishEvent(
                    NoteRecordingStoppedEvent(it.noteId, requireNotNull(it.id)),
                )
            }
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
