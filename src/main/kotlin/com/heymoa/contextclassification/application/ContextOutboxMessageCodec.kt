package com.heymoa.contextclassification.application

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.contextclassification.application.dto.ContextClassificationAppliedRangeProjection
import com.heymoa.contextclassification.application.dto.ContextClassificationBatchDelivery
import com.heymoa.contextclassification.application.dto.ContextOutboxDelivery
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
        if (row.type != BATCH_TYPE) json.fail("지원하지 않는 batch outbox입니다")
        return ContextClassificationBatchDelivery(
            row.id,
            row.noteId,
            row.occurredAt,
            ContextClassificationAppliedRangeProjection(
                row.runKey,
                json.long(root, "fromSequence"),
                json.long(root, "toSequence"),
                json.long(root, "fromStartedAtMs"),
                json.long(root, "toEndedAtMs"),
                json.enum(root, "applyStatus"),
                json.bool(root, "rawDeltaSaturated"),
                json.bool(root, "semanticUnitSaturated"),
                row.occurredAt,
            ),
        )
    }

    private companion object {
        const val BATCH_TYPE = "CONTEXT_CLASSIFICATION_BATCH_APPLIED"
    }
}
