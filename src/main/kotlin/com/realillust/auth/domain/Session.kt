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
    var sessionFamilyId: String,

    @Column(nullable = false)
    var userId: Long,

    @Column(nullable = false, unique = true)
    var refreshTokenHash: String,

    @Column(nullable = false)
    var expiresAt: Instant,

    @Column
    var userAgent: String?,

    @Column
    var revokedAt: Instant? = null,

    @Column
    var rotatedAt: Instant? = null,
) : AuditableEntity() {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0L

    fun isActive(now: Instant): Boolean {
        return revokedAt == null && rotatedAt == null && expiresAt.isAfter(now)
    }

    fun rotate(now: Instant) {
        rotatedAt = now
    }

    fun revoke(now: Instant) {
        revokedAt = now
    }
}
