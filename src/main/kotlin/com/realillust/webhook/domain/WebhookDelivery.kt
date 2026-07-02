package com.realillust.webhook.domain

import com.fasterxml.jackson.databind.JsonNode
import com.realillust.common.infra.persistence.AuditableEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.time.Instant
import java.util.*

@Entity
@Table(name = "webhook_deliveries")
class WebhookDelivery(
    @Column(name = "public_id", nullable = false, unique = true)
    val publicId: UUID,

    @Column(name = "endpoint_id", nullable = false)
    val endpointId: Long,

    @Column(name = "analysis_id", nullable = false)
    val analysisId: Long,

    @Column(name = "event_type", nullable = false, length = 64)
    val eventType: String,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    var status: WebhookDeliveryStatus,

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    val payload: JsonNode,

    @Column(nullable = false)
    var attempts: Int,

    @Column(name = "next_attempt_at", nullable = false)
    var nextAttemptAt: Instant,

    @Column(name = "locked_at")
    var lockedAt: Instant? = null,

    @Column(name = "locked_by", length = 128)
    var lockedBy: String? = null,

    @Column(name = "last_status_code")
    var lastStatusCode: Int? = null,

    @Column(name = "last_error_message", length = 1024)
    var lastErrorMessage: String? = null,
) : AuditableEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0L

    fun markDelivering(now: Instant, workerId: String) {
        status = WebhookDeliveryStatus.DELIVERING
        lockedAt = now
        lockedBy = workerId
    }

    fun markSucceeded(statusCode: Int) {
        status = WebhookDeliveryStatus.SUCCEEDED
        lastStatusCode = statusCode
        lastErrorMessage = null
        lockedAt = null
        lockedBy = null
    }

    fun markRetry(nextAttemptAt: Instant, statusCode: Int?, errorMessage: String?) {
        status = WebhookDeliveryStatus.PENDING
        attempts += 1
        this.nextAttemptAt = nextAttemptAt
        lastStatusCode = statusCode
        lastErrorMessage = errorMessage?.take(1024)
        lockedAt = null
        lockedBy = null
    }

    fun markAbandoned(statusCode: Int?, errorMessage: String?) {
        status = WebhookDeliveryStatus.ABANDONED
        attempts += 1
        lastStatusCode = statusCode
        lastErrorMessage = errorMessage?.take(1024)
        lockedAt = null
        lockedBy = null
    }
}
