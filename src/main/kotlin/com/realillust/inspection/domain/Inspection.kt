package com.realillust.inspection.domain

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
import tools.jackson.databind.JsonNode

@Entity
@Table(name = "inspections")
class Inspection(
    @Column(name = "public_id", nullable = false, unique = true, length = 64)
    val publicId: String,

    @Column(name = "organization_id", nullable = false)
    val organizationId: Long,

    @Column(name = "api_key_id", nullable = false)
    val apiKeyId: Long,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    val source: InspectionSource,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    val status: InspectionStatus,

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "request_payload", nullable = false, columnDefinition = "jsonb")
    val requestPayload: JsonNode,
) : AuditableEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0L
}
