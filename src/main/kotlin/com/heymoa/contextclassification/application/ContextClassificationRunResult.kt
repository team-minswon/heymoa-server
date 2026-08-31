package com.heymoa.contextclassification.application

import com.heymoa.common.domain.BaseException
import com.heymoa.contextclassification.domain.ContextClassificationRun
import com.heymoa.contextclassification.domain.ContextClassificationRunStatus
import java.time.Instant

data class ContextClassificationRunResult(
    val runKey: String,
    val noteId: String,
    val payloadHash: String,
    val conflictingPayloadHash: String?,
    val status: ContextClassificationRunStatus,
    val appliedOperationCount: Int,
    val appliedSemanticUnitCount: Int,
    val appliedAt: Instant?,
    val dropCount: Int,
    val candidateIds: List<String>,
) {
    val appliedCount: Int
        get() = appliedOperationCount
}

class ContextSnapshotStaleException : BaseException()

class ContextApplyInvalidException(val reason: ContextApplyRejectReason) : BaseException(reason.name)

class ContextTerminalReplayException(val httpStatus: Int, val responseBody: String) : BaseException()

internal fun ContextClassificationRun.terminalReplayException() = ContextTerminalReplayException(
    checkNotNull(terminalHttpStatus),
    checkNotNull(terminalBody),
)
