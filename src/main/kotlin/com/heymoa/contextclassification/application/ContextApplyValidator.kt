package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.AmendDelta
import com.heymoa.contextclassification.application.dto.ApplyContextClassificationCommand
import com.heymoa.contextclassification.application.dto.ClassificationDelta
import com.heymoa.contextclassification.application.dto.ContextClassificationSnapshotMaterial
import com.heymoa.contextclassification.application.dto.ContextEvidence
import com.heymoa.contextclassification.application.dto.ContextLineSource
import com.heymoa.contextclassification.application.dto.CorrectDelta
import com.heymoa.contextclassification.application.dto.CreateDelta
import com.heymoa.contextclassification.application.dto.ReaffirmDelta
import com.heymoa.contextclassification.application.dto.ResolveDelta
import com.heymoa.contextclassification.application.dto.ResolveResult
import com.heymoa.contextclassification.application.dto.RetractDelta
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateSemanticKey
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import org.springframework.stereotype.Component
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.Normalizer
import java.time.Instant

@Component
class ContextApplyValidator(
    private val contentValidator: ContextCandidateContentValidator = ContextCandidateContentValidator(),
) {
    operator fun invoke(command: ApplyContextClassificationCommand, snapshot: ContextClassificationSnapshotMaterial) {
        validateEnvelope(command)
        val lines = validateLines(command, snapshot)
        val heads = snapshot.candidateHeads.associateBy { it.candidateId }
        val shortlistIds = command.shortlist.map { it.candidateId }.toSet()
        if (command.shortlist.size > 12 || shortlistIds.size != command.shortlist.size) invalid()
        command.shortlist.forEach { shortlisted ->
            val head = heads[shortlisted.candidateId] ?: invalid()
            if (head.ordinal != shortlisted.ordinal || head.status != ContextCandidateStatus.OPEN) invalid()
        }

        val targets = command.deltas.mapNotNull(::targetId)
        if (targets.size != targets.toSet().size) invalid()
        command.deltas.forEach { delta -> validateDelta(delta, lines, heads, shortlistIds) }
    }

    private fun validateEnvelope(command: ApplyContextClassificationCommand) {
        val ordinals = command.deltas.map { it.outputOrdinal } + command.drops.map { it.outputOrdinal }
        val semanticUnits = command.deltas.sumOf { if (it is ResolveDelta) it.results.size else 1 }
        if (
            command.calculatedPayloadHash != command.payloadHash ||
            command.modelVersion.isBlank() || command.promptVersion.isBlank() || command.tokenizerVersion.isBlank() ||
            command.shortlistVersion != "v1" || command.fromSequence < 1 || command.toSequence < command.fromSequence ||
            (
                !command.contextFromSequenceOmitted && command.contextFromSequence != null &&
                    command.contextFromSequence !in 1 until command.fromSequence
                ) ||
            command.rawDeltaCount !in 0..7 || command.semanticUnitCount !in 0..7 ||
            command.rawDeltaCount != ordinals.size || ordinals.sorted() != (0 until command.rawDeltaCount).toList() ||
            command.semanticUnitCount != semanticUnits || command.partialInvalid != command.drops.isNotEmpty() ||
            command.rawDeltaSaturated != (command.rawDeltaCount == 7) ||
            command.semanticUnitSaturated != (
                command.semanticUnitCount == 7 || command.drops.any { it.reason == "SEMANTIC_UNIT_LIMIT" }
                ) ||
            command.drops.any { it.reason !in DROP_REASONS } ||
            !UTC_MILLIS.matches(command.runStartedAt) || !UTC_MILLIS.matches(command.runCompletedAt) ||
            Instant.parse(command.runCompletedAt).isBefore(Instant.parse(command.runStartedAt))
        ) {
            invalid()
        }
    }

    private fun validateLines(
        command: ApplyContextClassificationCommand,
        snapshot: ContextClassificationSnapshotMaterial,
    ): Map<Int, com.heymoa.contextclassification.application.dto.RenderedContextLine> {
        val lines = command.renderedLineMap.associateBy { it.line }
        val windowLines = command.renderedLineMap.filter { it.source == ContextLineSource.WINDOW }
        val batchLines = command.renderedLineMap.filter { it.source == ContextLineSource.BATCH }
        val selectedWindow = snapshot.contextWindow.takeLast(windowLines.size)
        if (
            lines.size != command.renderedLineMap.size ||
            lines.keys.sorted() != (1..lines.size).toList() ||
            command.renderedLineMap.map { it.segmentId }.toSet().size != command.renderedLineMap.size ||
            command.renderedLineMap != windowLines + batchLines ||
            (snapshot.contextWindow.isNotEmpty() && windowLines.isEmpty()) ||
            windowLines.map { it.segmentId } != selectedWindow.map { it.segmentId } ||
            windowLines.map { it.sequence } != selectedWindow.map { it.sequence } ||
            batchLines.map { it.segmentId } != snapshot.batch.map { it.segmentId } ||
            batchLines.map { it.sequence } != snapshot.batch.map { it.sequence }
        ) {
            invalid()
        }
        windowLines.forEachIndexed { index, line ->
            val segment = selectedWindow[index]
            val normalized = Normalizer.normalize(segment.text, Normalizer.Form.NFC)
            val codePoints = normalized.codePoints().toArray()
            if (
                line.sequence != segment.sequence || line.startOffset < 0 ||
                line.endOffset <= line.startOffset || line.endOffset > codePoints.size ||
                line.endOffset != codePoints.size ||
                (index > 0 && line.startOffset != 0)
            ) {
                invalid()
            }
            validateRenderedHash(line, codePoints)
        }
        batchLines.forEachIndexed { index, line ->
            val segment = snapshot.batch[index]
            val codePoints = Normalizer.normalize(segment.text, Normalizer.Form.NFC).codePoints().toArray()
            if (line.sequence != segment.sequence || line.startOffset != 0 ||
                line.endOffset != codePoints.size
            ) {
                invalid()
            }
            validateRenderedHash(line, codePoints)
        }
        return lines
    }

    private fun validateRenderedHash(
        line: com.heymoa.contextclassification.application.dto.RenderedContextLine,
        codePoints: IntArray,
    ) {
        val rendered = String(
            codePoints.copyOfRange(line.startOffset, line.endOffset),
            0,
            line.endOffset - line.startOffset,
        )
        if (sha256(rendered) != line.renderedTextHash) invalid()
    }

    private fun validateDelta(
        delta: ClassificationDelta,
        lines: Map<Int, com.heymoa.contextclassification.application.dto.RenderedContextLine>,
        heads: Map<String, com.heymoa.contextclassification.application.dto.ContextCandidateHead>,
        shortlistIds: Set<String>,
    ) {
        if (delta.outputOrdinal !in 0..6) invalid()
        when (delta) {
            is CreateDelta -> validateCreateLike(delta.content, delta.evidence, delta.contextAnchors, lines)

            is AmendDelta -> {
                val head = validateTarget(delta.targetCandidateId, delta.expectedTargetRevision, heads, shortlistIds)
                validateContent(delta.content)
                if (nfc(delta.content) == nfc(head.content)) invalid()
                validateEvidence(
                    delta.evidence,
                    lines,
                    setOf(ContextEvidenceRole.SUPPORTS, ContextEvidenceRole.CONDITIONS, ContextEvidenceRole.REFERENCES),
                )
                if (delta.evidence.all { it.role == ContextEvidenceRole.REFERENCES }) invalid()
                validateAnchors(delta.contextAnchors, lines)
            }

            is CorrectDelta -> {
                val head = validateTarget(delta.targetCandidateId, delta.expectedTargetRevision, heads, shortlistIds)
                validateContent(delta.content)
                if (nfc(delta.content) == nfc(head.content)) invalid()
                validateEvidence(
                    delta.evidence,
                    lines,
                    setOf(ContextEvidenceRole.SUPPORTS, ContextEvidenceRole.REFUTES, ContextEvidenceRole.REFERENCES),
                    2,
                )
                if (delta.evidence.none { it.role == ContextEvidenceRole.SUPPORTS } ||
                    delta.evidence.none { it.role == ContextEvidenceRole.REFUTES }
                ) {
                    invalid()
                }
                validateAnchors(delta.contextAnchors, lines)
            }

            is RetractDelta -> {
                validateTarget(delta.targetCandidateId, delta.expectedTargetRevision, heads, shortlistIds)
                validateEvidence(delta.evidence, lines, setOf(ContextEvidenceRole.RETRACTS))
                validateAnchors(delta.contextAnchors, lines)
            }

            is ResolveDelta -> {
                val head = validateTarget(delta.targetCandidateId, delta.expectedTargetRevision, heads, shortlistIds)
                if (head.kind != ContextCandidateKind.QUESTION || delta.results.size !in 1..3 ||
                    delta.results.map { it.resultOrdinal }.sorted() != delta.results.indices.toList()
                ) {
                    invalid()
                }
                // 읽기 경로(ContextOperationOutboxDecoder)와 같은 기준으로 본다. 여기서 통과시키고
                // 거기서 거절하면 원장에는 들어갔는데 outbox 만 영구 격리되어 이벤트가 안 나간다.
                if (
                    ContextCandidateSemanticKey.hasDuplicate(
                        delta.results.map { ContextCandidateSemanticKey.of(it.resultKind, it.content) },
                    )
                ) {
                    invalid()
                }
                delta.results.forEach { validateResolveResult(it, lines) }
            }

            is ReaffirmDelta -> {
                validateTarget(delta.targetCandidateId, delta.expectedTargetRevision, heads, shortlistIds)
                validateCreateLike("valid", delta.evidence, delta.contextAnchors, lines)
            }
        }
    }

    private fun validateResolveResult(
        result: ResolveResult,
        lines: Map<Int, com.heymoa.contextclassification.application.dto.RenderedContextLine>,
    ) {
        if (result.resultKind == ContextCandidateKind.QUESTION) invalid()
        validateCreateLike(result.content, result.evidence, result.contextAnchors, lines)
    }

    private fun validateCreateLike(
        content: String,
        evidence: List<ContextEvidence>,
        anchors: List<Int>,
        lines: Map<Int, com.heymoa.contextclassification.application.dto.RenderedContextLine>,
    ) {
        validateContent(content)
        validateEvidence(evidence, lines, setOf(ContextEvidenceRole.SUPPORTS, ContextEvidenceRole.REFERENCES))
        if (evidence.none { it.role == ContextEvidenceRole.SUPPORTS }) invalid()
        validateAnchors(anchors, lines)
    }

    private fun validateEvidence(
        evidence: List<ContextEvidence>,
        lines: Map<Int, com.heymoa.contextclassification.application.dto.RenderedContextLine>,
        allowedRoles: Set<ContextEvidenceRole>,
        minimum: Int = 1,
    ) {
        if (evidence.size !in minimum..3 || evidence.distinct().size != evidence.size) invalid()
        evidence.forEach { item ->
            val line = lines[item.line] ?: invalid()
            if (item.role !in allowedRoles ||
                (item.role != ContextEvidenceRole.REFERENCES && line.source != ContextLineSource.BATCH)
            ) {
                invalid()
            }
        }
    }

    private fun validateAnchors(
        anchors: List<Int>,
        lines: Map<Int, com.heymoa.contextclassification.application.dto.RenderedContextLine>,
    ) {
        if (anchors.size > 3 || anchors.distinct().size != anchors.size) invalid()
        if (anchors.any { lines[it]?.source != ContextLineSource.WINDOW }) invalid()
    }

    private fun validateTarget(
        candidateId: String,
        expectedRevision: Long,
        heads: Map<String, com.heymoa.contextclassification.application.dto.ContextCandidateHead>,
        shortlistIds: Set<String>,
    ): com.heymoa.contextclassification.application.dto.ContextCandidateHead {
        val head = heads[candidateId] ?: invalid()
        if (candidateId !in shortlistIds || expectedRevision != head.revisionNo ||
            head.status != ContextCandidateStatus.OPEN
        ) {
            invalid()
        }
        return head
    }

    private fun validateContent(content: String) {
        contentValidator(content)
    }

    private fun targetId(delta: ClassificationDelta): String? = when (delta) {
        is CreateDelta -> null
        is AmendDelta -> delta.targetCandidateId
        is CorrectDelta -> delta.targetCandidateId
        is RetractDelta -> delta.targetCandidateId
        is ResolveDelta -> delta.targetCandidateId
        is ReaffirmDelta -> delta.targetCandidateId
    }

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(StandardCharsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    private fun invalid(): Nothing = throw ContextApplyInvalidException()

    private fun nfc(value: String) = Normalizer.normalize(value, Normalizer.Form.NFC)

    companion object {
        private val UTC_MILLIS = Regex(
            "^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}\\.[0-9]{3}Z$",
        )
        private val DROP_REASONS = setOf(
            "SCHEMA_INVALID", "UNKNOWN_LINE", "INVALID_LINE_SOURCE", "UNKNOWN_ORDINAL", "CLOSED_TARGET",
            "INVALID_TARGET_KIND", "INVALID_TARGET_REVISION", "DUPLICATE_TARGET", "INVALID_EVIDENCE_ROLE",
            "OPERATION_INVARIANT", "SEMANTIC_UNIT_LIMIT",
        )
    }
}
