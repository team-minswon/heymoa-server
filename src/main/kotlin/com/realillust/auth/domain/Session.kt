package com.realillust.auth.domain

import com.realillust.common.infra.persistence.AuditableEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "sessions")
class Session(
    @Id
    @Column(length = 36)
    val id: String = java.util.UUID.randomUUID().toString(),

    @Column(nullable = false, length = 36)
    var userId: String,

    @Column(nullable = false, unique = true)
    var token: String,

    @Column(nullable = false)
    var expiresAt: Instant,

    @Column
    var ipAddress: String? = null,

    @Column
    var userAgent: String? = null,
) : AuditableEntity() {

    fun isActive(now: Instant): Boolean {
        return expiresAt.isAfter(now)
    }
}
