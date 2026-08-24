package com.heymoa.contextclassification.application

import com.fasterxml.jackson.core.type.TypeReference
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.common.domain.BaseException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

class ContextRunNotFoundException : BaseException()

@Service
class GetContextClassificationRunService(
    private val repository: ContextClassificationRunRepository,
    private val objectMapper: ObjectMapper,
) {
    @Transactional(readOnly = true)
    operator fun invoke(noteId: String, runKey: String): ContextClassificationRunResult {
        val run = repository.findByRunKey(runKey) ?: throw ContextRunNotFoundException()
        if (run.noteId != noteId) throw ContextRunKeyNoteMismatchException()
        if (
            run.status == com.heymoa.contextclassification.domain.ContextClassificationRunStatus.REJECTED_STALE ||
            run.status == com.heymoa.contextclassification.domain.ContextClassificationRunStatus.REJECTED_INVALID
        ) {
            throw run.terminalReplayException()
        }
        return ContextClassificationRunResult(
            runKey = run.runKey,
            noteId = run.noteId,
            payloadHash = run.payloadHash,
            conflictingPayloadHash = null,
            status = run.status,
            appliedOperationCount = run.appliedCount ?: 0,
            appliedSemanticUnitCount = run.appliedSemanticUnitCount ?: 0,
            appliedAt = run.appliedAt,
            dropCount = run.dropCount ?: 0,
            candidateIds = run.candidateIdsJson?.let {
                objectMapper.readValue(it, object : TypeReference<List<String>>() {})
            }.orEmpty(),
        )
    }
}
