package com.realillust.analysis.domain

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
import java.util.*

@Entity
@Table(name = "analyses")
class Analysis(
    @Column(name = "public_id", nullable = false, unique = true)
    val publicId: UUID,

    @Column(name = "organization_id", nullable = false)
    val organizationId: Long,

    @Column(name = "api_key_id", nullable = false)
    val apiKeyId: Long,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    val source: AnalysisSource,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    var status: AnalysisStatus,

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "request_payload", nullable = false, columnDefinition = "jsonb")
    val requestPayload: JsonNode,
) : AuditableEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0L

    fun markQueued() {
        status = AnalysisStatus.QUEUED
    }

    fun markProcessing() {
        status = AnalysisStatus.PROCESSING
    }

    fun markSucceeded() {
        status = AnalysisStatus.SUCCEEDED
    }

    fun markFailed() {
        status = AnalysisStatus.FAILED
    }

    fun markExpired() {
        status = AnalysisStatus.EXPIRED
    }
}
