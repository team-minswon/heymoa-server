package com.heymoa.idempotency.application

data class IdempotencyRequestContext(
    val organizationId: Long,
    val apiKeyId: Long,
    val idempotencyKey: String,
    val requestFingerprint: String,
)
