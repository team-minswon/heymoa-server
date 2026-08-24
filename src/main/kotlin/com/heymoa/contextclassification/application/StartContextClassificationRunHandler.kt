package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.domain.ContextClassificationRun
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Component
class StartContextClassificationRunHandler(private val repository: ContextClassificationRunRepository) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(noteId: String, runKey: String, payloadHash: String): ContextClassificationRun {
        require(RUN_KEY.matches(runKey)) { "runKey 형식이 올바르지 않습니다." }
        repository.insertInProgress(noteId, runKey, payloadHash)
        val run = checkNotNull(repository.findByRunKey(runKey))
        if (run.noteId != noteId) throw ContextRunKeyNoteMismatchException()
        if (run.payloadHash != payloadHash) throw ContextRunKeyPayloadMismatchException()
        return run
    }

    companion object {
        private val RUN_KEY = Regex("^[A-Za-z0-9_-]{1,64}$")
    }
}
