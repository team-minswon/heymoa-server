package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.contextclassification.application.exception.TranscriptAnalysisRunNoteMismatchException
import com.heymoa.contextclassification.domain.TranscriptAnalysisRun
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/** run 행은 apply 와 다른 트랜잭션에서 만든다. apply 가 거절돼 롤백돼도 run 은 남아야 재전송이 같은 답을 받는다. */
@Component
class StartTranscriptAnalysisRunHandler(
    private val runRepository: TranscriptAnalysisRunRepository,
    private val noteRepository: NoteRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(command: ApplyTranscriptAnalysisRunCommand): TranscriptAnalysisRun {
        noteRepository.findById(command.noteId) ?: throw NoteNotFoundException()
        val started = runRepository.saveIfAbsent(
            TranscriptAnalysisRun.start(
                id = command.runId,
                noteId = command.noteId,
                startSequence = command.fromSequence,
                endSequence = command.toSequence,
                dropReasons = command.drops.map { it.name },
            ),
        )
        val run = checkNotNull(runRepository.findById(command.runId))
        if (run.noteId != command.noteId) throw TranscriptAnalysisRunNoteMismatchException()
        if (started) {
            log.info(
                "전사 분석 run 접수: noteId={}, runId={}, startSequence={}, endSequence={}, dropCount={}",
                run.noteId,
                run.id,
                run.startSequence,
                run.endSequence,
                run.dropReasons.size,
            )
        }
        return run
    }
}
