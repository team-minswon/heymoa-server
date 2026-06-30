package com.realillust.webhook.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "webhook_attempts")
class WebhookAttempt(
    @Column(name = "webhook_delivery_id", nullable = false)
    val webhookDeliveryId: Long,

    @Column(name = "attempt_number", nullable = false)
    val attemptNumber: Int,

    @Column(name = "response_status")
    val responseStatus: Int?,

    @Column(name = "error_type", length = 64)
    val errorType: String?,

    @Column(name = "response_body_excerpt", length = 1024)
    val responseBodyExcerpt: String?,

    @Column(name = "latency_ms", nullable = false)
    val latencyMs: Int,

    @Column(name = "created_at", nullable = false)
    val createdAt: Instant,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0L
}
