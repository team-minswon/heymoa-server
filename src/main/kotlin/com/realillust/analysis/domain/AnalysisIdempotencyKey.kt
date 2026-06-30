package com.realillust.analysis.domain

import com.realillust.common.infra.persistence.AuditableEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "analysis_idempotency_keys")
class AnalysisIdempotencyKey(
    @Column(name = "organization_id", nullable = false)
    val organizationId: Long,

    @Column(name = "api_key_id", nullable = false)
    val apiKeyId: Long,

    @Column(name = "idempotency_key", nullable = false, length = 255)
    val idempotencyKey: String,

    @Column(name = "request_hash", nullable = false, length = 64)
    val requestHash: String,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    var status: AnalysisIdempotencyKeyStatus,

    @Column(name = "analysis_id")
    var analysisId: Long? = null,

    @Column(name = "response_status_code")
    var responseStatusCode: Int? = null,

    @Column(name = "response_payload", columnDefinition = "text")
    var responsePayload: String? = null,
) : AuditableEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0L

    fun complete(analysisId: Long, statusCode: Int, payload: String) {
        this.status = AnalysisIdempotencyKeyStatus.COMPLETED
        this.analysisId = analysisId
        this.responseStatusCode = statusCode
        this.responsePayload = payload
    }
}
