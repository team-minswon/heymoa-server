package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.domain.ContextClassificationRun
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Component
class StartContextClassificationRunHandler(
    private val repository: ContextClassificationRunRepository,
    private val noteRepository: NoteRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(noteId: String, runKey: String, payloadHash: String): ContextClassificationRun {
        require(RUN_KEY.matches(runKey)) { "runKey 형식이 올바르지 않습니다." }
        // 노트 확인이 insert 보다 먼저다. 뒤에 두면 없는 noteId 에 대해 FK 위반이 먼저 터져
        // 계약이 약속한 404 대신 500 이 나간다. 락은 잡지 않는다 — 본문의 apply 가 따로 잡는다.
        noteRepository.findById(noteId) ?: throw NoteNotFoundException()
        repository.insertInProgress(noteId, runKey, payloadHash)
        val run = checkNotNull(repository.findByRunKey(runKey))
        if (run.noteId != noteId) throw ContextRunKeyNoteMismatchException()
        if (run.payloadHash != payloadHash) throw ContextRunKeyPayloadMismatchException()
        log.info(
            "문맥 분류 run 접수: noteId={}, runKey={}, runId={}, status={}",
            noteId,
            runKey,
            run.id,
            run.status,
        )
        return run
    }

    companion object {
        private val RUN_KEY = Regex("^[0-9A-HJKMNP-TV-Z]{13}$")
    }
}
