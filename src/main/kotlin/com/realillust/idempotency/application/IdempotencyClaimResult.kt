package com.realillust.idempotency.application

sealed interface IdempotencyClaimResult {
    data object Claimed : IdempotencyClaimResult
    data object Conflict : IdempotencyClaimResult
    data object InProgress : IdempotencyClaimResult

    data class Replay(
        val statusCode: Int,
        val responseBody: String,
        val contentType: String?,
    ) : IdempotencyClaimResult
}
