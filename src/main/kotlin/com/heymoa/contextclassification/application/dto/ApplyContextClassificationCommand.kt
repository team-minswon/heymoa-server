package com.heymoa.contextclassification.application.dto

import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextEvidenceRole

enum class ContextLineSource { WINDOW, BATCH }

enum class ContextShortlistChannel { RECENT, KIND_LEXICAL, HYBRID }

data class RenderedContextLine(
    val line: Int,
    val source: ContextLineSource,
    val segmentId: String,
    val sequence: Long,
    val startOffset: Int,
    val endOffset: Int,
    val renderedTextHash: String,
)

data class ContextEvidence(val role: ContextEvidenceRole, val line: Int)

data class ShortlistedContextCandidate(val ordinal: Int, val candidateId: String, val channel: ContextShortlistChannel)

sealed interface ClassificationDelta {
    val outputOrdinal: Int
}

data class CreateDelta(
    override val outputOrdinal: Int,
    val resultKind: ContextCandidateKind,
    val content: String,
    val evidence: List<ContextEvidence>,
    val contextAnchors: List<Int>,
) : ClassificationDelta

data class AmendDelta(
    override val outputOrdinal: Int,
    val targetCandidateId: String,
    val expectedTargetRevision: Long,
    val content: String,
    val evidence: List<ContextEvidence>,
    val contextAnchors: List<Int>,
) : ClassificationDelta

data class CorrectDelta(
    override val outputOrdinal: Int,
    val targetCandidateId: String,
    val expectedTargetRevision: Long,
    val content: String,
    val evidence: List<ContextEvidence>,
    val contextAnchors: List<Int>,
) : ClassificationDelta

data class RetractDelta(
    override val outputOrdinal: Int,
    val targetCandidateId: String,
    val expectedTargetRevision: Long,
    val evidence: List<ContextEvidence>,
    val contextAnchors: List<Int>,
) : ClassificationDelta

data class ResolveDelta(
    override val outputOrdinal: Int,
    val targetCandidateId: String,
    val expectedTargetRevision: Long,
    val results: List<ResolveResult>,
) : ClassificationDelta

data class ResolveResult(
    val resultOrdinal: Int,
    val resultKind: ContextCandidateKind,
    val content: String,
    val evidence: List<ContextEvidence>,
    val contextAnchors: List<Int>,
)

data class ReaffirmDelta(
    override val outputOrdinal: Int,
    val targetCandidateId: String,
    val expectedTargetRevision: Long,
    val evidence: List<ContextEvidence>,
    val contextAnchors: List<Int>,
) : ClassificationDelta

data class DroppedContextDelta(val outputOrdinal: Int, val reason: String)

data class ApplyContextClassificationCommand(
    val noteId: String,
    val runKey: String,
    val payloadHash: String,
    val snapshotKey: String,
    val fromSequence: Long,
    val toSequence: Long,
    val contextFromSequence: Long? = null,
    val contextFromSequenceOmitted: Boolean = true,
    val renderedLineMap: List<RenderedContextLine>,
    val deltas: List<ClassificationDelta>,
    val drops: List<DroppedContextDelta>,
    val partialInvalid: Boolean,
    val calculatedPayloadHash: String = payloadHash,
    val modelVersion: String = "test-model",
    val promptVersion: String = "test-prompt",
    val tokenizerVersion: String = "test-tokenizer",
    val shortlistVersion: String = "v1",
    val shortlist: List<ShortlistedContextCandidate> = emptyList(),
    val rawDeltaCount: Int = deltas.size + drops.size,
    val semanticUnitCount: Int = deltas.sumOf { if (it is ResolveDelta) it.results.size else 1 },
    val rawDeltaSaturated: Boolean = rawDeltaCount == 7,
    val semanticUnitSaturated: Boolean = semanticUnitCount == 7 || drops.any { it.reason == "SEMANTIC_UNIT_LIMIT" },
    val runStartedAt: String = "2026-08-21T01:02:03.123Z",
    val runCompletedAt: String = "2026-08-21T01:02:03.456Z",
)
