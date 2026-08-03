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

    /**
     * 직전 토큰의 해시. 회전 직후 짧은 유예 동안만 살아 있다.
     *
     * 회전이 유예 없는 1회용이면 같은 토큰으로 거의 동시에 온 두 번째 요청이 세션을 못 찾는다.
     * 그건 탈취가 아니라 경쟁이라, 여기서 흡수한다 (APP-347).
     */
    @Column
    var previousToken: String? = null
        protected set

    @Column
    var previousTokenExpiresAt: Instant? = null
        protected set

    @Column
    var ipAddress: String? = ipAddress
        protected set

    @Column
    var userAgent: String? = userAgent
        protected set

    fun rotate(
        token: String,
        expiresAt: Instant,
        previousTokenExpiresAt: Instant,
        ipAddress: String?,
        userAgent: String?,
    ) {
        this.previousToken = this.token
        this.previousTokenExpiresAt = previousTokenExpiresAt
        this.token = token
        this.expiresAt = expiresAt
        this.ipAddress = ipAddress
        this.userAgent = userAgent
    }

    fun revoke(now: Instant) {
        this.revokedAt = now
    }

    /** 직전 토큰을 아직 받아 줘도 되는가. 회전한 적이 없으면 false다. */
    fun acceptsPreviousToken(now: Instant): Boolean = previousTokenExpiresAt?.isAfter(now) == true
}
