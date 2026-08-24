package com.heymoa.contextclassification.presentation.api.dto

import com.fasterxml.jackson.databind.JsonNode
import com.heymoa.contextclassification.application.dto.AmendDelta
import com.heymoa.contextclassification.application.dto.ApplyContextClassificationCommand
import com.heymoa.contextclassification.application.dto.ClassificationDelta
import com.heymoa.contextclassification.application.dto.ContextEvidence
import com.heymoa.contextclassification.application.dto.ContextLineSource
import com.heymoa.contextclassification.application.dto.ContextShortlistChannel
import com.heymoa.contextclassification.application.dto.CorrectDelta
import com.heymoa.contextclassification.application.dto.CreateDelta
import com.heymoa.contextclassification.application.dto.DroppedContextDelta
import com.heymoa.contextclassification.application.dto.ReaffirmDelta
import com.heymoa.contextclassification.application.dto.RenderedContextLine
import com.heymoa.contextclassification.application.dto.ResolveDelta
import com.heymoa.contextclassification.application.dto.ResolveResult
import com.heymoa.contextclassification.application.dto.RetractDelta
import com.heymoa.contextclassification.application.dto.ShortlistedContextCandidate
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextEvidenceRole

data class ApplyRunRequest(private val root: JsonNode) {
    fun toCommand(noteId: String, runKey: String, calculatedPayloadHash: String): ApplyContextClassificationCommand {
        require(root.requiredInt("schemaVersion") == 1)
        val fields = root.fieldNames().asSequence().toSet()
        require(fields == REQUIRED_FIELDS || fields == LEGACY_FIELDS)
        val contextFromSequenceOmitted = "contextFromSequence" !in fields
        val drops = root.requiredArray("drops").map { drop ->
            drop.requireFields(DROP_FIELDS)
            drop.required("rawDelta")
            DroppedContextDelta(drop.requiredInt("outputOrdinal"), drop.requiredText("reason"))
        }
        val partialInvalid = root.requiredBoolean("partialInvalid")
        require(partialInvalid == drops.isNotEmpty())
        return ApplyContextClassificationCommand(
            noteId = noteId,
            runKey = runKey,
            payloadHash = root.requiredText("payloadHash"),
            snapshotKey = root.requiredText("snapshotKey"),
            fromSequence = root.requiredLong("fromSequence"),
            toSequence = root.requiredLong("toSequence"),
            contextFromSequence = if (contextFromSequenceOmitted) null else root.nullableLong("contextFromSequence"),
            contextFromSequenceOmitted = contextFromSequenceOmitted,
            renderedLineMap = root.requiredArray("renderedLineMap").map(::line),
            deltas = root.requiredArray("deltas").map(::delta),
            drops = drops,
            partialInvalid = partialInvalid,
            calculatedPayloadHash = calculatedPayloadHash,
            modelVersion = root.requiredNonBlankText("modelVersion"),
            promptVersion = root.requiredNonBlankText("promptVersion"),
            tokenizerVersion = root.requiredNonBlankText("tokenizerVersion"),
            shortlistVersion = root.requiredText("shortlistVersion"),
            shortlist = root.requiredArray("shortlist").map { shortlisted ->
                shortlisted.requireFields(SHORTLIST_FIELDS)
                ShortlistedContextCandidate(
                    shortlisted.requiredInt("ordinal"),
                    shortlisted.requiredText("candidateId"),
                    ContextShortlistChannel.valueOf(shortlisted.requiredText("channel")),
                )
            },
            rawDeltaCount = root.requiredInt("rawDeltaCount"),
            semanticUnitCount = root.requiredInt("semanticUnitCount"),
            rawDeltaSaturated = root.requiredBoolean("rawDeltaSaturated"),
            semanticUnitSaturated = root.requiredBoolean("semanticUnitSaturated"),
            runStartedAt = root.requiredText("runStartedAt"),
            runCompletedAt = root.requiredText("runCompletedAt"),
        )
    }

    private fun line(node: JsonNode): RenderedContextLine {
        node.requireFields(LINE_FIELDS)
        return RenderedContextLine(
            line = node.requiredInt("line"),
            source = ContextLineSource.valueOf(node.requiredText("source")),
            segmentId = node.requiredText("segmentId"),
            sequence = node.requiredLong("sequence"),
            startOffset = node.requiredInt("startOffset"),
            endOffset = node.requiredInt("endOffset"),
            renderedTextHash = node.requiredText("renderedTextHash"),
        )
    }

    private fun delta(node: JsonNode): ClassificationDelta {
        val ordinal = node.requiredInt("outputOrdinal")
        return when (val operation = node.requiredText("operation")) {
            "CREATE" -> {
                node.requireFields(CREATE_FIELDS)
                CreateDelta(
                    ordinal,
                    ContextCandidateKind.valueOf(node.requiredText("resultKind")),
                    node.requiredText("content"),
                    node.evidence(),
                    node.anchors(),
                )
            }

            "AMEND" -> {
                node.requireFields(CHANGE_FIELDS)
                AmendDelta(
                    ordinal,
                    node.requiredText("targetCandidateId"),
                    node.requiredLong("expectedTargetRevision"),
                    node.requiredText("content"),
                    node.evidence(),
                    node.anchors(),
                )
            }

            "CORRECT" -> {
                node.requireFields(CHANGE_FIELDS)
                CorrectDelta(
                    ordinal,
                    node.requiredText("targetCandidateId"),
                    node.requiredLong("expectedTargetRevision"),
                    node.requiredText("content"),
                    node.evidence(),
                    node.anchors(),
                )
            }

            "RETRACT" -> {
                node.requireFields(TARGET_FIELDS)
                RetractDelta(
                    ordinal,
                    node.requiredText("targetCandidateId"),
                    node.requiredLong("expectedTargetRevision"),
                    node.evidence(),
                    node.anchors(),
                )
            }

            "RESOLVE" -> {
                node.requireFields(RESOLVE_FIELDS)
                ResolveDelta(
                    ordinal,
                    node.requiredText("targetCandidateId"),
                    node.requiredLong("expectedTargetRevision"),
                    node.requiredArray("results").map { result ->
                        result.requireFields(RESULT_FIELDS)
                        ResolveResult(
                            result.requiredInt("resultOrdinal"),
                            ContextCandidateKind.valueOf(result.requiredText("resultKind")),
                            result.requiredText("content"),
                            result.evidence(),
                            result.anchors(),
                        )
                    },
                )
            }

            "REAFFIRM" -> {
                node.requireFields(TARGET_FIELDS)
                ReaffirmDelta(
                    ordinal,
                    node.requiredText("targetCandidateId"),
                    node.requiredLong("expectedTargetRevision"),
                    node.evidence(),
                    node.anchors(),
                )
            }

            else -> throw IllegalArgumentException("지원하지 않는 delta operation입니다: $operation")
        }
    }

    private fun JsonNode.evidence(): List<ContextEvidence> = requiredArray("evidence").map {
        it.requireFields(EVIDENCE_FIELDS)
        ContextEvidence(ContextEvidenceRole.valueOf(it.requiredText("role")), it.requiredInt("line"))
    }

    private fun JsonNode.anchors(): List<Int> = requiredArray("contextAnchors").map { anchor ->
        if (!anchor.isIntegralNumber || !anchor.canConvertToInt()) {
            throw IllegalArgumentException("contextAnchors 항목은 Int 범위의 정수여야 합니다.")
        }
        anchor.intValue()
    }

    private fun JsonNode.requireFields(fields: Set<String>) {
        require(isObject && fieldNames().asSequence().toSet() == fields) { "object 필드가 계약과 다릅니다." }
    }

    private fun JsonNode.required(name: String): JsonNode =
        get(name) ?: throw IllegalArgumentException("$name 필드가 필요합니다.")
    private fun JsonNode.requiredText(name: String): String = required(name).takeIf(JsonNode::isTextual)?.textValue()
        ?: throw IllegalArgumentException("$name 필드는 문자열이어야 합니다.")
    private fun JsonNode.requiredNonBlankText(name: String): String = requiredText(name).takeIf { it.isNotBlank() }
        ?: throw IllegalArgumentException("$name 필드는 비어 있을 수 없습니다.")
    private fun JsonNode.requiredInt(name: String): Int = required(name)
        .takeIf { it.isIntegralNumber && it.canConvertToInt() }
        ?.intValue()
        ?: throw IllegalArgumentException("$name 필드는 정수여야 합니다.")
    private fun JsonNode.requiredLong(name: String): Long =
        required(name).takeIf { it.isIntegralNumber && it.canConvertToLong() }?.longValue()
            ?: throw IllegalArgumentException("$name 필드는 정수여야 합니다.")
    private fun JsonNode.nullableLong(name: String): Long? = required(name).let {
        if (it.isNull) {
            null
        } else {
            it.takeIf { value -> value.isIntegralNumber && value.canConvertToLong() }?.longValue()
                ?: throw IllegalArgumentException("$name 필드는 null 또는 정수여야 합니다.")
        }
    }
    private fun JsonNode.requiredBoolean(name: String): Boolean =
        required(name).takeIf(JsonNode::isBoolean)?.booleanValue()
            ?: throw IllegalArgumentException("$name 필드는 boolean이어야 합니다.")
    private fun JsonNode.requiredArray(name: String): List<JsonNode> =
        required(name).takeIf(JsonNode::isArray)?.toList()
            ?: throw IllegalArgumentException("$name 필드는 배열이어야 합니다.")

    companion object {
        private val REQUIRED_FIELDS = setOf(
            "schemaVersion", "snapshotKey", "payloadHash", "fromSequence", "toSequence",
            "contextFromSequence",
            "modelVersion", "promptVersion", "tokenizerVersion", "shortlistVersion", "renderedLineMap",
            "shortlist", "rawDeltaCount", "semanticUnitCount", "deltas", "drops", "partialInvalid",
            "rawDeltaSaturated", "semanticUnitSaturated", "runStartedAt", "runCompletedAt",
        )
        private val LEGACY_FIELDS = REQUIRED_FIELDS - "contextFromSequence"
        private val LINE_FIELDS = setOf(
            "line",
            "source",
            "segmentId",
            "sequence",
            "startOffset",
            "endOffset",
            "renderedTextHash",
        )
        private val SHORTLIST_FIELDS = setOf("ordinal", "candidateId", "channel")
        private val DROP_FIELDS = setOf("outputOrdinal", "reason", "rawDelta")
        private val EVIDENCE_FIELDS = setOf("role", "line")
        private val CREATE_FIELDS = setOf(
            "outputOrdinal",
            "operation",
            "resultKind",
            "content",
            "evidence",
            "contextAnchors",
        )
        private val CHANGE_FIELDS = setOf(
            "outputOrdinal",
            "operation",
            "targetCandidateId",
            "expectedTargetRevision",
            "content",
            "evidence",
            "contextAnchors",
        )
        private val TARGET_FIELDS = setOf(
            "outputOrdinal",
            "operation",
            "targetCandidateId",
            "expectedTargetRevision",
            "evidence",
            "contextAnchors",
        )
        private val RESOLVE_FIELDS = setOf(
            "outputOrdinal",
            "operation",
            "targetCandidateId",
            "expectedTargetRevision",
            "results",
        )
        private val RESULT_FIELDS = setOf(
            "resultOrdinal",
            "resultKind",
            "content",
            "evidence",
            "contextAnchors",
        )
    }
}
