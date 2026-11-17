package com.heymoa.auth.domain

import java.time.Instant

class Session private constructor(
    val id: String?,
    val userId: String,
    val token: String,
    expiresAt: Instant,
    revokedAt: Instant?,
    /** 회전하던 시절 직전 토큰의 해시이고 같은 세션의 별칭으로 받습니다. 세션이 사는 동안 거두지 않습니다 — DB 락은 HTTP 응답 순서를 지켜 주지 않습니다. */
    val previousToken: String?,
    ipAddress: String?,
    userAgent: String?,
    val createdAt: Instant?,
    val updatedAt: Instant?,
) {
    var expiresAt: Instant = expiresAt
        private set

    var revokedAt: Instant? = revokedAt
        private set

    var ipAddress: String? = ipAddress
        private set

    var userAgent: String? = userAgent
        private set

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
