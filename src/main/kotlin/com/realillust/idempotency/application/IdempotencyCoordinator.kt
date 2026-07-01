package com.realillust.idempotency.application

import com.realillust.idempotency.domain.IdempotencyKey
import com.realillust.idempotency.domain.IdempotencyKeyStatus
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

@Component
class IdempotencyCoordinator(
    private val repository: IdempotencyKeyRepository,
) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun claim(context: IdempotencyRequestContext): IdempotencyClaimResult {
        val now = OffsetDateTime.now()
        val existing = repository.findByScopedKey(
            organizationId = context.organizationId,
            apiKeyId = context.apiKeyId,
            idempotencyKey = context.idempotencyKey,
        )

        if (existing != null) {
            return resolveExisting(existing = existing, context = context, now = now)
        }

        return try {
            repository.save(
                IdempotencyKey(
                    organizationId = context.organizationId,
                    apiKeyId = context.apiKeyId,
                    idempotencyKey = context.idempotencyKey,
                    requestFingerprint = context.requestFingerprint,
                    status = IdempotencyKeyStatus.PROCESSING,
                    lockedUntil = now.plusMinutes(PROCESSING_LOCK_MINUTES),
                    expiresAt = now.plusHours(RETENTION_HOURS),
                ),
            )
            IdempotencyClaimResult.Claimed
        } catch (e: DataIntegrityViolationException) {
            IdempotencyClaimResult.InProgress
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun complete(
        context: IdempotencyRequestContext,
        statusCode: Int,
        responseBody: String,
        contentType: String?,
    ) {
        val key = repository.findByScopedKey(
            organizationId = context.organizationId,
            apiKeyId = context.apiKeyId,
            idempotencyKey = context.idempotencyKey,
        ) ?: return

        if (key.requestFingerprint != context.requestFingerprint || key.status == IdempotencyKeyStatus.COMPLETED) {
            return
        }

        key.complete(
            statusCode = statusCode,
            body = responseBody,
            contentType = contentType,
            completedAt = OffsetDateTime.now(),
        )
        repository.save(key)
    }

    private fun resolveExisting(
        existing: IdempotencyKey,
        context: IdempotencyRequestContext,
        now: OffsetDateTime,
    ): IdempotencyClaimResult {
        if (existing.requestFingerprint != context.requestFingerprint) {
            return IdempotencyClaimResult.Conflict
        }

        return when (existing.status) {
            IdempotencyKeyStatus.COMPLETED -> IdempotencyClaimResult.Replay(
                statusCode = requireNotNull(existing.responseStatusCode),
                responseBody = existing.responseBody.orEmpty(),
                contentType = existing.responseContentType,
            )

            IdempotencyKeyStatus.PROCESSING -> {
                if (existing.isProcessing(now)) {
                    IdempotencyClaimResult.InProgress
                } else {
                    existing.reclaim(
                        lockedUntil = now.plusMinutes(PROCESSING_LOCK_MINUTES),
                        expiresAt = now.plusHours(RETENTION_HOURS),
                    )
                    repository.save(existing)
                    IdempotencyClaimResult.Claimed
                }
            }
        }
    }

    companion object {
        private const val PROCESSING_LOCK_MINUTES = 5L
        private const val RETENTION_HOURS = 24L
    }
}
