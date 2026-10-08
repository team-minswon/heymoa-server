package com.heymoa.auth.domain

import java.time.Instant

/**
 * 로그인 세션이다. 순수 도메인 모델이다 — JPA 를 모른다. 매핑은 영속 모듈의 `SessionEntity` 가 한다(APP-959).
 *
 * [id] 와 감사 시각은 **저장 전에는 null** 이고 `save` 가 돌려준 인스턴스에 채워진다. 모델은 영속 컨텍스트에 붙어 있지 않아
 * [extend]·[revoke] 는 **변경 감지로 반영되지 않는다** — 부르는 쪽이 `SessionRepository.save` 를 명시한다.
 * `Session` 에 `@Version` 이 없어 갱신·폐기는 `findByTokenForUpdate` 의 비관적 락 안에서 읽고 저장한다(`RefreshTokensService`).
 */
class Session private constructor(
    val id: String?,
    val userId: String,
    /**
     * 리프레시 토큰의 해시. **로그인 때 정해지면 로그아웃까지 바뀌지 않는다** (APP-624).
     *
     * 회전하던 동안 같은 클래스의 로그인 끊김이 네 번 났다(APP-286·344·347·599). 전부 회전이
     * 이 값을 바꾸는데 그 응답이 브라우저에 닿지 않아서였다. 값이 안 바뀌면 사라진 응답의 대가는
     * access token 하나다.
     */
    val token: String,
    expiresAt: Instant,
    revokedAt: Instant?,
    /**
     * 회전하던 시절에 남은 직전 토큰의 해시. 회전 응답을 잃은 브라우저가 이 값을 들고 있으므로
     * 같은 세션의 **별칭**으로 받는다. **세션이 사는 동안 거두지 않는다** — 현재 토큰이 왔다고
     * 지우면, 그 전에 다른 탭이 보낸 직전 값 요청이 뒤늦게 도착하거나 직전 값 응답이 현재 값
     * 응답보다 늦게 도착해 브라우저를 지워진 값으로 되돌린다. DB 락은 HTTP 응답 순서를 지켜
     * 주지 않는다.
     */
    val previousToken: String?,
    ipAddress: String?,
    userAgent: String?,
    val createdAt: Instant?,
    val updatedAt: Instant?,
) {
    var expiresAt: Instant = expiresAt
        private set

    // 생성자로 받지 않는다. 폐기는 revoke()만 지나야 한다 — 파라미터로 열어 두면
    // 폐기된 세션을 처음부터 만들어 저장하는 경로가 생긴다. 되살릴 때만 restore 가 연다.
    var revokedAt: Instant? = revokedAt
        private set

    var ipAddress: String? = ipAddress
        private set

    var userAgent: String? = userAgent
        private set

    /** 갱신으로 이어 쓴다. 토큰 값은 건드리지 않는다. */
    fun extend(expiresAt: Instant, ipAddress: String?, userAgent: String?) {
        this.expiresAt = expiresAt
        this.ipAddress = ipAddress
        this.userAgent = userAgent
    }

    fun revoke(now: Instant) {
        this.revokedAt = now
    }

    companion object {
        fun create(
            userId: String,
            token: String,
            expiresAt: Instant,
            ipAddress: String? = null,
            userAgent: String? = null,
            previousToken: String? = null,
        ): Session = Session(null, userId, token, expiresAt, null, previousToken, ipAddress, userAgent, null, null)

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다 — 새 세션은 만들 수 없다. */
        fun restore(
            id: String,
            userId: String,
            token: String,
            expiresAt: Instant,
            revokedAt: Instant?,
            previousToken: String?,
            ipAddress: String?,
            userAgent: String?,
            createdAt: Instant,
            updatedAt: Instant,
        ): Session = Session(
            id, userId, token, expiresAt, revokedAt, previousToken, ipAddress, userAgent, createdAt, updatedAt,
        )
    }
}
