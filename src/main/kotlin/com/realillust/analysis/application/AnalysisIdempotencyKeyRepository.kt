package com.realillust.analysis.application

import com.realillust.analysis.domain.AnalysisIdempotencyKey

interface AnalysisIdempotencyKeyRepository {
    fun save(key: AnalysisIdempotencyKey): AnalysisIdempotencyKey
    fun findByOrganizationIdAndApiKeyIdAndIdempotencyKey(
        organizationId: Long,
        apiKeyId: Long,
        idempotencyKey: String,
    ): AnalysisIdempotencyKey?
}
