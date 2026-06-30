package com.realillust.analysis.infra.persistence

import com.realillust.analysis.domain.AnalysisIdempotencyKey
import org.springframework.data.jpa.repository.JpaRepository

interface AnalysisIdempotencyKeyJpaRepository : JpaRepository<AnalysisIdempotencyKey, Long> {
    fun findByOrganizationIdAndApiKeyIdAndIdempotencyKey(
        organizationId: Long,
        apiKeyId: Long,
        idempotencyKey: String,
    ): AnalysisIdempotencyKey?
}
