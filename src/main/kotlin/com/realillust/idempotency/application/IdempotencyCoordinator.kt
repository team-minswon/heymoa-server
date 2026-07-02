package com.realillust.idempotency.application

import com.realillust.idempotency.domain.IdempotencyKey
import com.realillust.idempotency.domain.IdempotencyKeyStatus
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.Instant

@Component
class IdempotencyCoordinator(private val repository: IdempotencyKeyRepository, private val clock: Clock) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun claim(context: IdempotencyRequestContext): IdempotencyClaimResult {
        val now = Instant.now(clock)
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
                    lockedUntil = now.plus(PROCESSING_LOCK_TTL),
                    expiresAt = now.plus(RETENTION_TTL),
                ),
            )
            IdempotencyClaimResult.Claimed
        } catch (e: DataIntegrityViolationException) {
            IdempotencyClaimResult.InProgress
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun complete(context: IdempotencyRequestContext, statusCode: Int, responseBody: String, contentType: String?) {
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
            completedAt = Instant.now(clock),
        )
        repository.save(key)
    }

    private fun resolveExisting(
        existing: IdempotencyKey,
        context: IdempotencyRequestContext,
        now: Instant,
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
                        lockedUntil = now.plus(PROCESSING_LOCK_TTL),
                        expiresAt = now.plus(RETENTION_TTL),
                    )
                    repository.save(existing)
                    IdempotencyClaimResult.Claimed
                }
            }
        }
    }

    companion object {
        private val PROCESSING_LOCK_TTL: Duration = Duration.ofMinutes(5)
        private val RETENTION_TTL: Duration = Duration.ofHours(24)
    }
}
