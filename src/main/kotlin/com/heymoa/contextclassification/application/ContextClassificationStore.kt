package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ContextEvidence
import com.heymoa.contextclassification.application.dto.RenderedContextLine
import com.heymoa.contextclassification.domain.ContextCandidateKind

interface ContextClassificationStore {
    fun createCandidate(
        noteId: String,
        runId: String,
        operationId: String,
        kind: ContextCandidateKind,
        content: String,
        evidence: List<ContextEvidence>,
        anchors: List<Int>,
        lines: Map<Int, RenderedContextLine>,
    ): String

    fun reviseCandidate(
        runId: String,
        operationId: String,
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
        operationId: String,
        questionCandidateId: String,
        closedQuestionRevisionNo: Long,
        resultCandidateIds: List<Pair<Int, String>>,
    )

    fun reaffirmCandidate(
        runId: String,
        candidateId: String,
        expectedRevision: Long,
        evidence: List<ContextEvidence>,
        lines: Map<Int, RenderedContextLine>,
    )

    fun saveDrop(runId: String, outputOrdinal: Int, reason: String)
}
