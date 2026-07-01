package com.realillust.idempotency.domain

import com.realillust.common.infra.persistence.AuditableEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.OffsetDateTime

@Entity
@Table(name = "idempotency_keys")
class IdempotencyKey(
    @Column(name = "organization_id", nullable = false)
    val organizationId: Long,

    @Column(name = "api_key_id", nullable = false)
    val apiKeyId: Long,

    @Column(name = "idempotency_key", nullable = false, length = 255)
    val idempotencyKey: String,

    @Column(name = "request_fingerprint", nullable = false, length = 64)
    val requestFingerprint: String,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    var status: IdempotencyKeyStatus,

    @Column(name = "response_status_code")
    var responseStatusCode: Int? = null,

    @Column(name = "response_body", columnDefinition = "text")
    var responseBody: String? = null,

    @Column(name = "response_content_type", length = 255)
    var responseContentType: String? = null,

    @Column(name = "locked_until")
    var lockedUntil: OffsetDateTime? = null,

    @Column(name = "completed_at")
    var completedAt: OffsetDateTime? = null,

    @Column(name = "expires_at", nullable = false)
    var expiresAt: OffsetDateTime,
) : AuditableEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0L

    fun isProcessing(now: OffsetDateTime): Boolean =
        status == IdempotencyKeyStatus.PROCESSING && lockedUntil?.isAfter(now) == true

    fun isStaleProcessing(now: OffsetDateTime): Boolean =
        status == IdempotencyKeyStatus.PROCESSING && lockedUntil?.isAfter(now) != true

    fun reclaim(lockedUntil: OffsetDateTime, expiresAt: OffsetDateTime) {
        this.status = IdempotencyKeyStatus.PROCESSING
        this.lockedUntil = lockedUntil
        this.expiresAt = expiresAt
    }

    fun complete(statusCode: Int, body: String, contentType: String?, completedAt: OffsetDateTime) {
        this.status = IdempotencyKeyStatus.COMPLETED
        this.responseStatusCode = statusCode
        this.responseBody = body
        this.responseContentType = contentType
        this.completedAt = completedAt
        this.lockedUntil = null
    }
}
