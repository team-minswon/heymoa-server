package com.heymoa.contextclassification.application

import java.time.Instant

enum class ContextOutboxSource { OPERATION, BATCH }

data class ContextOutboxRow(
    val source: ContextOutboxSource,
    val id: String,
    val noteId: String,
    val runId: String,
    val runKey: String,
    val outputOrdinal: Int?,
    val type: String,
    val eventVersion: Int,
    val payload: String,
    val occurredAt: Instant,
)

enum class ContextOutboxFailureCode { PAYLOAD_DECODE_FAILED, TRANSCRIPT_PROJECTION_FAILED }

interface ContextOutboxDeliveryRepository {
    fun lockPending(limit: Int): List<ContextOutboxRow>

    fun markPublished(row: ContextOutboxRow, publishedAt: Instant)

    fun markFailed(row: ContextOutboxRow, failedAt: Instant, failureCode: ContextOutboxFailureCode)
}
