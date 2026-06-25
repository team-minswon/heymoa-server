package com.realillust.organization.domain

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
@Table(name = "organization_entitlements")
class OrganizationEntitlement(
    @Column(nullable = false)
    val organizationId: Long,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    val planCode: PlanCode,
) : AuditableEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0L
}
