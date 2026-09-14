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

    /**
     * 회전 응답이 브라우저에 닿지 못했을 때 직전 토큰으로 되돌아올 수 있는 기한 (APP-599).
     * 유예가 경쟁을 흡수하는 창이라면 이것은 유실을 복구하는 창이다. 유예보다 훨씬 길다.
     */
    @Column
    var previousTokenHealUntil: Instant? = null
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
        previousTokenHealUntil: Instant?,
        ipAddress: String?,
        userAgent: String?,
    ) {
        this.previousToken = this.token
        this.previousTokenExpiresAt = previousTokenExpiresAt
        this.previousTokenHealUntil = previousTokenHealUntil
        this.token = token
        this.expiresAt = expiresAt
        this.ipAddress = ipAddress
        this.userAgent = userAgent
    }

    /**
     * 배달되지 못한 현재 토큰을 버리고 새로 발급한다.
     *
     * previousToken은 그대로다 — 클라이언트가 실제로 든 것이 그것이라, 이 응답마저 유실돼도
     * 다음에 같은 자리로 온다. rotate()처럼 previous를 덮으면 그 클라이언트는 두 세대 뒤가 된다.
     * 유예는 다시 켠다 — 다른 채널이 유예 안에 같은 토큰으로 오면 access만 받아야 이 토큰이 산다.
     */
    fun reissueUndelivered(token: String, expiresAt: Instant, previousTokenExpiresAt: Instant) {
        this.token = token
        this.expiresAt = expiresAt
        this.previousTokenExpiresAt = previousTokenExpiresAt
    }

    fun revoke(now: Instant) {
        this.revokedAt = now
    }

    /** 직전 토큰을 아직 받아 줘도 되는가. 회전한 적이 없으면 false다. */
    fun acceptsPreviousToken(now: Instant): Boolean = previousTokenExpiresAt?.isAfter(now) == true

    /** 유예는 지났지만 직전 토큰으로 새 쌍을 내줘도 되는가. 회전한 적이 없으면 false다. */
    fun acceptsPreviousTokenForHeal(now: Instant): Boolean = previousTokenHealUntil?.isAfter(now) == true
}
