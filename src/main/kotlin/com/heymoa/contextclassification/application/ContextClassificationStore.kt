package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ContextEvidence
import com.heymoa.contextclassification.application.dto.RenderedContextLine
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextClassificationRunStatus
import java.time.Instant

interface ContextClassificationStore {
    fun createCandidate(
        noteId: String,
        runId: String,
        outputOrdinal: Int,
        operation: String,
        kind: ContextCandidateKind,
        content: String,
        evidence: List<ContextEvidence>,
        anchors: List<Int>,
        lines: Map<Int, RenderedContextLine>,
    ): String

    fun reviseCandidate(
        runId: String,
        outputOrdinal: Int,
        operation: String,
        candidateId: String,
        expectedRevision: Long,
        content: String?,
        closeStatus: String?,
        closeReason: String?,
        evidence: List<ContextEvidence>,
        anchors: List<Int>,
        lines: Map<Int, RenderedContextLine>,
    )

    fun createResolution(
        runId: String,
        outputOrdinal: Int,
        questionCandidateId: String,
        closedQuestionRevisionNo: Long,
        resultCandidateIds: List<Pair<Int, String>>,
    )

    fun reaffirmCandidate(
        runId: String,
        outputOrdinal: Int,
        candidateId: String,
        expectedRevision: Long,
        evidence: List<ContextEvidence>,
        anchors: List<Int>,
        lines: Map<Int, RenderedContextLine>,
    )

    fun saveDrop(runId: String, outputOrdinal: Int, reason: String)

    fun saveOperationOutbox(runId: String, outputOrdinal: Int, appliedAt: Instant)

    fun saveSuccessfulRunRange(
        runId: String,
        fromSequence: Long,
        toSequence: Long,
        rawDeltaSaturated: Boolean,
        semanticUnitSaturated: Boolean,
    )

    fun saveBatchOutbox(
        runId: String,
        applyStatus: ContextClassificationRunStatus,
        fromSequence: Long,
        toSequence: Long,
        fromStartedAtMs: Long,
        toEndedAtMs: Long,
        rawDeltaSaturated: Boolean,
        semanticUnitSaturated: Boolean,
        appliedAt: Instant,
    )
}
