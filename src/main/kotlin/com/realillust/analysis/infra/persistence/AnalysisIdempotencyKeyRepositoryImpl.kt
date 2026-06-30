package com.realillust.analysis.infra.persistence

import com.realillust.analysis.application.AnalysisIdempotencyKeyRepository
import com.realillust.analysis.domain.AnalysisIdempotencyKey
import org.springframework.stereotype.Repository

@Repository
class AnalysisIdempotencyKeyRepositoryImpl(private val jpaRepository: AnalysisIdempotencyKeyJpaRepository) :
    AnalysisIdempotencyKeyRepository {
    override fun save(key: AnalysisIdempotencyKey): AnalysisIdempotencyKey = jpaRepository.save(key)

    override fun findByOrganizationIdAndApiKeyIdAndIdempotencyKey(
        organizationId: Long,
        apiKeyId: Long,
        idempotencyKey: String,
    ): AnalysisIdempotencyKey? = jpaRepository.findByOrganizationIdAndApiKeyIdAndIdempotencyKey(
        organizationId,
        apiKeyId,
        idempotencyKey,
    )
}
