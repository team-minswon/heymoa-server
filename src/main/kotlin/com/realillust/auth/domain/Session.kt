package com.realillust.auth.domain

import com.realillust.common.infra.persistence.AuditableEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "sessions")
class Session(
    @Column(nullable = false)
    val userId: Long,

    @Column(nullable = false, unique = true)
    var token: String,

    @Column(nullable = false)
    var expiresAt: Instant,

    @Column
    var revokedAt: Instant? = null,

    @Column(length = 45)
    var ipAddress: String? = null,

    @Column(length = 512)
    var userAgent: String? = null,
) : AuditableEntity() {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0L

    fun rotate(
        token: String,
        expiresAt: Instant,
        ipAddress: String?,
        userAgent: String?,
    ) {
        this.token = token
        this.expiresAt = expiresAt
        this.ipAddress = ipAddress
        this.userAgent = userAgent
    }

    fun revoke(now: Instant) {
        revokedAt = now
    }

    fun isActive(now: Instant): Boolean {
        return revokedAt == null && expiresAt.isAfter(now)
    }
}
