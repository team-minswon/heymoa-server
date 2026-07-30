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

    // 생성자로 받지 않는다. 폐기는 revoke()만 지나야 한다 — 파라미터로 열어 두면
    // 폐기된 세션을 처음부터 만들어 저장하는 경로가 생긴다.
    @Column
    var revokedAt: Instant? = null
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
