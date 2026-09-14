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
    previousToken: String? = null,
    previousTokenExpiresAt: Instant? = null,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    /**
     * 리프레시 토큰의 해시. **로그인 때 정해지면 로그아웃까지 바뀌지 않는다** (APP-624).
     *
     * 회전하던 동안 같은 클래스의 로그인 끊김이 네 번 났다(APP-286·344·347·599). 전부 회전이
     * 이 값을 바꾸는데 그 응답이 브라우저에 닿지 않아서였다. 값이 안 바뀌면 사라진 응답의 대가는
     * access token 하나다.
     */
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
     * 회전하던 시절에 남은 직전 토큰의 해시. 회전 응답을 잃은 브라우저가 이 값을 들고 있으므로
     * 같은 세션의 **별칭**으로 받는다. 현재 토큰이 제시되면 거둔다 — 쿠키 저장소는 브라우저당
     * 하나라 현재 값을 든 브라우저는 이 값을 들고 있지 않다.
     *
     * 아래 세 열은 previous 를 든 브라우저가 남지 않은 뒤 2차에서 함께 지운다. 그때까지 스키마
     * 검증(`ddl-auto: validate`)이 통과하도록 매핑만 남긴다.
     */
    @Column
    var previousToken: String? = previousToken
        protected set

    /** 회전하던 시절의 경쟁 유예. 이 시각까지는 직전 값을 든 요청이 아직 날아오는 중일 수 있다. */
    @Column
    var previousTokenExpiresAt: Instant? = previousTokenExpiresAt
        protected set

    @Column
    var previousTokenHealUntil: Instant? = null
        protected set

    @Column
    var ipAddress: String? = ipAddress
        protected set

    @Column
    var userAgent: String? = userAgent
        protected set

    /** 갱신으로 이어 쓴다. 토큰 값은 건드리지 않는다. */
    fun extend(expiresAt: Instant, ipAddress: String?, userAgent: String?) {
        this.expiresAt = expiresAt
        this.ipAddress = ipAddress
        this.userAgent = userAgent
    }

    /**
     * 현재 토큰이 제시됐다고 곧바로 별칭을 거두지 않는다. 배포 직전 회전이 현재 값을 심었어도,
     * 다른 탭이 그 전에 보낸 요청은 직전 값을 들고 뒤늦게 도착한다. 그 경쟁 유예가 지난 뒤에만 거둔다.
     */
    fun canForgetPreviousToken(now: Instant): Boolean = previousTokenExpiresAt?.isAfter(now) != true

    fun forgetPreviousToken() {
        this.previousToken = null
        this.previousTokenExpiresAt = null
        this.previousTokenHealUntil = null
    }

    fun revoke(now: Instant) {
        this.revokedAt = now
    }
}
