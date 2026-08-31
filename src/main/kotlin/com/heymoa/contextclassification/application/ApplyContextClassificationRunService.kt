package com.heymoa.contextclassification.application

import com.fasterxml.jackson.core.type.TypeReference
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.contextclassification.application.dto.ApplyContextClassificationCommand
import com.heymoa.contextclassification.domain.ContextClassificationRun
import com.heymoa.contextclassification.domain.ContextClassificationRunStatus
import org.springframework.stereotype.Service

@Service
class ApplyContextClassificationRunService(
    private val startRunHandler: StartContextClassificationRunHandler,
    private val applyRunHandler: ApplyContextClassificationRunHandler,
    private val rejectRunHandler: RejectContextClassificationRunHandler,
    private val objectMapper: ObjectMapper,
) {
    operator fun invoke(command: ApplyContextClassificationCommand): ContextClassificationRunResult {
        if (command.calculatedPayloadHash != command.payloadHash) {
            throw ContextApplyInvalidException(ContextApplyRejectReason.PAYLOAD_HASH_MISMATCH)
        }
        val run = startRunHandler(command.noteId, command.runKey, command.payloadHash)
        if (run.status != ContextClassificationRunStatus.IN_PROGRESS) return run.replay()
        return try {
            applyRunHandler(command)
        } catch (exception: ContextSnapshotStaleException) {
            throw rejectRunHandler(command.runKey, ContextTerminalRejection.STALE)
        } catch (exception: ContextApplyInvalidException) {
            throw rejectRunHandler(command.runKey, ContextTerminalRejection.INVALID, exception.reason)
        }
    }

    private fun ContextClassificationRun.replay(): ContextClassificationRunResult = when (status) {
        ContextClassificationRunStatus.REJECTED_STALE,
        ContextClassificationRunStatus.REJECTED_INVALID,
        -> throw terminalReplayException()

        else -> toResult()
    }

    private fun ContextClassificationRun.toResult() = ContextClassificationRunResult(
        runKey = runKey,
        noteId = noteId,
        payloadHash = payloadHash,
        conflictingPayloadHash = null,
        status = status,
        appliedOperationCount = appliedCount ?: 0,
        appliedSemanticUnitCount = appliedSemanticUnitCount ?: 0,
        appliedAt = appliedAt,
        dropCount = dropCount ?: 0,
        candidateIds = candidateIdsJson?.let {
            objectMapper.readValue(it, object : TypeReference<List<String>>() {})
        }.orEmpty(),
    )
}
