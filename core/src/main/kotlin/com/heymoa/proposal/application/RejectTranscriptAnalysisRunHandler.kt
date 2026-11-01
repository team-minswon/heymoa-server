package com.heymoa.proposal.application

import com.heymoa.note.application.NoteRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Component
class RejectTranscriptAnalysisRunHandler(
    private val runRepository: TranscriptAnalysisRunRepository,
    private val clock: Clock,
    private val noteRepository: NoteRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 이 호출이 run 을 닫았으면 `true`. 이미 종결됐거나 노트가 지워졌으면 아무것도 쓰지 않고 `false` 다. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(runId: String, reason: String): Boolean {
        // 적용이 롤백된 뒤 노트가 지워졌으면 run 도 CASCADE 로 사라졌다. 기록할 곳이 없고, 원래 거절(400)이 그대로 나가야 한다(APP-1394)
        val noteId = runRepository.findNoteIdById(runId)
        if (noteId == null || noteRepository.findByIdForUpdate(noteId) == null) {
            log.info("전사 분석 run 거절 기록 건너뜀: runId={}, reason=note_deleted", runId)
            return false
        }
        val run = checkNotNull(runRepository.findByIdForUpdate(runId))
        if (run.completed) return false
        run.reject(reason, clock.instant(), runRepository.nextCompletionOrder(noteId))
        runRepository.save(run)
        log.warn("전사 분석 run 거절: noteId={}, runId={}, reason={}", run.noteId, run.id, reason)
        return true
    }
}
