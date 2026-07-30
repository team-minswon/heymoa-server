package com.heymoa.auth.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "sessions")
class Session(
    @Column(nullable = false)
    val userId: String,
    token: String,
    expiresAt: Instant,
    revokedAt: Instant? = null,
    ipAddress: String? = null,
    userAgent: String? = null,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(nullable = false, unique = true)
    var token: String = token
        protected set

    @Column(nullable = false)
    var expiresAt: Instant = expiresAt
        protected set

    @Column
    var revokedAt: Instant? = revokedAt
        protected set

    @Column
    var ipAddress: String? = ipAddress
        protected set

    @Column
    var userAgent: String? = userAgent
        protected set

    fun rotate(token: String, expiresAt: Instant, ipAddress: String?, userAgent: String?) {
        this.token = token
        this.expiresAt = expiresAt
        this.ipAddress = ipAddress
        this.userAgent = userAgent
    }

    fun revoke(now: Instant) {
        this.revokedAt = now
    }
}
