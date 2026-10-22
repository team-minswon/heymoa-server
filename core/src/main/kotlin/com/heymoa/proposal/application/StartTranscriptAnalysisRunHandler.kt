package com.heymoa.proposal.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.application.exception.TranscriptAnalysisRunNoteMismatchException
import com.heymoa.proposal.domain.TranscriptAnalysisDropReason
import com.heymoa.proposal.domain.TranscriptAnalysisRun
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * run 행은 apply 와 다른 트랜잭션에서 만든다. apply 가 거절돼 롤백돼도 run 은 남아야 재전송이 같은 답을 받는다.
 *
 * 노트를 잠근 뒤 run 을 넣는다(삭제 잠금 규칙, `NoteSessionLock.kt`). 잠그지 않고 읽기만 하면 그 사이 커밋된 삭제를 INSERT 의 FK
 * 검사가 먼저 만나 500 이 된다(APP-1393).
 */
@Component
class StartTranscriptAnalysisRunHandler(
    private val runRepository: TranscriptAnalysisRunRepository,
    private val noteRepository: NoteRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(command: ApplyTranscriptAnalysisRunCommand): TranscriptAnalysisRun {
        noteRepository.findByIdForUpdate(command.noteId) ?: throw NoteNotFoundException()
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
                "전사 분석 run 접수: noteId={}, runId={}, fromSeq={}, toSeq={}, dropCount={}",
                run.noteId,
                run.id,
                run.startSequence,
                run.endSequence,
                run.dropReasons.size,
            )
            if (TranscriptAnalysisDropReason.UNKNOWN.name in run.dropReasons) {
                log.warn(
                    "모르는 버림 사유 대체 완료: noteId={}, runId={}, unknownCount={}",
                    run.noteId,
                    run.id,
                    run.dropReasons.count { it == TranscriptAnalysisDropReason.UNKNOWN.name },
                )
            }
        }
        return run
    }
}
