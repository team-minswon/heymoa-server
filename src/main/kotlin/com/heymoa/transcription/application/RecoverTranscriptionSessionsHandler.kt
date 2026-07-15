package com.heymoa.transcription.application

import com.heymoa.transcription.domain.TranscriptionSessionEndReason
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
    @Transactional
    override fun run(args: ApplicationArguments) {
        val now = clock.instant()
        sessionRepository.findAllOpenForUpdate().forEach {
            it.interrupt(TranscriptionSessionEndReason.INTERNAL_ERROR, now)
        }
    }
}
