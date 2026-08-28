package com.heymoa.contextclassification.application

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.contextclassification.application.dto.ContextClassificationAppliedRangeProjection
import com.heymoa.contextclassification.application.dto.ContextClassificationBatchDelivery
import com.heymoa.contextclassification.application.dto.ContextOutboxDelivery
import com.heymoa.contextclassification.domain.ContextClassificationRunStatus
import org.springframework.stereotype.Component

@Component
class ContextOutboxMessageCodec(objectMapper: ObjectMapper) {
    private val json = StrictOutboxJsonReader(objectMapper)
    private val operationDecoder = ContextOperationOutboxDecoder(json)

    fun decode(row: ContextOutboxRow): ContextOutboxDelivery {
        val root = json.parse(row.payload)
        return when (row.source) {
            ContextOutboxSource.OPERATION -> operationDecoder.decode(row, root)
            ContextOutboxSource.BATCH -> decodeBatch(row, root)
        }
    }

    private fun decodeBatch(row: ContextOutboxRow, root: JsonNode): ContextClassificationBatchDelivery {
        if (row.type != BATCH_TYPE || row.eventVersion != 1) json.fail("지원하지 않는 batch outbox입니다")
        json.exact(root, BATCH_FIELDS)
        val eventId = json.tsid(root, "outboxEventId")
        val noteId = json.tsid(root, "noteId")
        val appliedAt = json.instant(root, "appliedAt")
        val runKey = json.runKey(root, "runKey")
        if (eventId != row.id || noteId != row.noteId || appliedAt != row.occurredAt || runKey != row.runKey) {
            json.fail("batch outbox identity가 일치하지 않습니다")
        }
        val fromSequence = json.long(root, "fromSequence")
        val toSequence = json.long(root, "toSequence")
        val fromStartedAtMs = json.long(root, "fromStartedAtMs")
        val toEndedAtMs = json.long(root, "toEndedAtMs")
        if (fromSequence < 1 ||
            toSequence < fromSequence ||
            fromStartedAtMs < 0 ||
            toEndedAtMs < fromStartedAtMs
        ) {
            json.fail("batch range가 올바르지 않습니다")
        }
        val status = json.enum<ContextClassificationRunStatus>(root, "applyStatus")
        if (status !in SUCCESSFUL_STATUSES) json.fail("batch status가 successful이 아닙니다")
        return ContextClassificationBatchDelivery(
            row.id,
            row.noteId,
            row.occurredAt,
            ContextClassificationAppliedRangeProjection(
                runKey,
                fromSequence,
                toSequence,
                fromStartedAtMs,
                toEndedAtMs,
                status,
                json.bool(root, "rawDeltaSaturated"),
                json.bool(root, "semanticUnitSaturated"),
                appliedAt,
            ),
        )
    }

    private companion object {
        const val BATCH_TYPE = "CONTEXT_CLASSIFICATION_BATCH_APPLIED"
        val SUCCESSFUL_STATUSES = setOf(
            ContextClassificationRunStatus.APPLIED,
            ContextClassificationRunStatus.PARTIAL_RECORDED,
        )
        val BATCH_FIELDS = setOf(
            "outboxEventId", "runKey", "noteId", "applyStatus", "fromSequence", "toSequence", "fromStartedAtMs",
            "toEndedAtMs", "rawDeltaSaturated", "semanticUnitSaturated", "appliedAt",
        )
    }
}
