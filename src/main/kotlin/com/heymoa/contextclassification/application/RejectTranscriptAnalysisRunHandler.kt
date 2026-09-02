package com.heymoa.contextclassification.application

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Component
class RejectTranscriptAnalysisRunHandler(
    private val runRepository: TranscriptAnalysisRunRepository,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(runId: String, reason: String) {
        val run = checkNotNull(runRepository.findByIdForUpdate(runId))
        if (run.completed) return
        run.reject(reason, clock.instant())
        log.warn("전사 분석 run 거절: noteId={}, runId={}, reason={}", run.noteId, run.id, reason)
    }
}
