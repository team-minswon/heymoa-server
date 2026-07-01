package com.realillust.idempotency.application

data class IdempotencyRequestContext(
    val organizationId: Long,
    val apiKeyId: Long,
    val idempotencyKey: String,
    val requestFingerprint: String,
)
