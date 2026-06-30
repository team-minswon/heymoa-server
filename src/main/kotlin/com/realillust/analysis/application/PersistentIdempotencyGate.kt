package com.realillust.analysis.application

import com.realillust.analysis.application.dto.AnalysisAdmissionContext
import com.realillust.analysis.application.dto.AnalysisReceiptResult
import com.realillust.analysis.application.exception.IdempotencyConflictException
import com.realillust.analysis.application.exception.IdempotencyInProgressException
import com.realillust.analysis.domain.AnalysisIdempotencyKey
import com.realillust.analysis.domain.AnalysisIdempotencyKeyStatus
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper

@Component
class PersistentIdempotencyGate(
    private val repository: AnalysisIdempotencyKeyRepository,
    private val objectMapper: ObjectMapper,
) : IdempotencyGate {

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    override fun checkOrClaim(context: AnalysisAdmissionContext, requestHash: String): IdempotencyResult {
        val key = context.idempotencyKey ?: return IdempotencyResult.Proceed

        val existing = repository.findByOrganizationIdAndApiKeyIdAndIdempotencyKey(
            context.organizationId,
            context.apiKeyId,
            key,
        )

        if (existing != null) {
            if (existing.requestHash != requestHash) {
                throw IdempotencyConflictException()
            }
            return when (existing.status) {
                AnalysisIdempotencyKeyStatus.PROCESSING -> throw IdempotencyInProgressException()

                AnalysisIdempotencyKeyStatus.COMPLETED -> {
                    val payload =
                        requireNotNull(existing.responsePayload) { "Completed record must have response payload" }
                    val result = objectMapper.readValue(payload, AnalysisReceiptResult::class.java)
                    IdempotencyResult.Replay(result)
                }
            }
        }

        try {
            repository.save(
                AnalysisIdempotencyKey(
                    organizationId = context.organizationId,
                    apiKeyId = context.apiKeyId,
                    idempotencyKey = key,
                    requestHash = requestHash,
                    status = AnalysisIdempotencyKeyStatus.PROCESSING,
                ),
            )
        } catch (e: DataIntegrityViolationException) {
            // 동시 요청이 같은 키로 INSERT를 시도한 경우 → 이미 처리 중인 요청이 있음
            throw IdempotencyInProgressException()
        }
        return IdempotencyResult.Proceed
    }

    @Transactional
    override fun complete(
        context: AnalysisAdmissionContext,
        requestHash: String,
        analysisId: Long,
        result: AnalysisReceiptResult,
    ) {
        val key = context.idempotencyKey ?: return

        val existing = requireNotNull(
            repository.findByOrganizationIdAndApiKeyIdAndIdempotencyKey(
                context.organizationId,
                context.apiKeyId,
                key,
            ),
        ) { "Idempotency key record not found on complete" }

        val payload = objectMapper.writeValueAsString(result)
        existing.complete(analysisId, 202, payload)
        repository.save(existing)
    }
}
