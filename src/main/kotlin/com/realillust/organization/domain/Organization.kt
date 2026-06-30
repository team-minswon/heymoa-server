package com.realillust.organization.domain

import com.realillust.common.infra.persistence.AuditableEntity
import com.realillust.organization.application.exception.OrganizationInvalidNameException
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "organizations")
class Organization(
    @Column(name = "public_id", nullable = false, unique = true, length = 32)
    val publicId: String,

    @Column(nullable = false)
    var name: String,
) : AuditableEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0L

    fun rename(newName: String) {
        if (newName.isBlank() || newName.length > 255) {
            throw OrganizationInvalidNameException()
        }
        this.name = newName
    }
}
