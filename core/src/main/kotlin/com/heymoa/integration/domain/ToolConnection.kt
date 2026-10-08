package com.heymoa.integration.domain

import com.heymoa.shared.domain.ToolProvider
import java.time.Instant

/**
 * 워크스페이스의 도구(Linear·GitHub 등) 연결이다. 순수 도메인 모델이다 — JPA 를 모른다. 매핑은 영속 모듈의
 * `ToolConnectionEntity` 가 한다(APP-959).
 *
 * [id] 와 감사 시각은 **저장 전에는 null** 이고 `save` 가 돌려준 인스턴스에 채워진다. 모델은 영속 컨텍스트에 붙어 있지 않아
 * [reconnect]·[updateTokens] 는 **변경 감지로 반영되지 않는다** — 부르는 쪽이 `ToolConnectionRepository.save` 를 명시한다.
 */
class ToolConnection private constructor(
    val id: String?,
    val workspaceId: String,
    val provider: ToolProvider,
    connectedByUserId: String,
    encryptedAccessToken: String,
    encryptedRefreshToken: String?,
    accessTokenExpiresAt: Instant?,
    scope: String?,
    val createdAt: Instant?,
    val updatedAt: Instant?,
) {
    /** 마지막으로 연동(또는 재연동)을 수행한 ADMIN — 상태 조회의 connectedBy 표시에 쓴다. */
    var connectedByUserId: String = connectedByUserId
        private set

    var encryptedAccessToken: String = encryptedAccessToken
        private set

    var encryptedRefreshToken: String? = encryptedRefreshToken
        private set

    var accessTokenExpiresAt: Instant? = accessTokenExpiresAt
        private set

    var scope: String? = scope
        private set

    /** 토큰 갱신(refresh). 연동 수행자는 바뀌지 않는다. */
    fun updateTokens(
        encryptedAccessToken: String,
        encryptedRefreshToken: String?,
        accessTokenExpiresAt: Instant?,
        scope: String?,
    ) {
        require(encryptedAccessToken.isNotBlank()) { "access token은 비어 있을 수 없습니다." }
        this.encryptedAccessToken = encryptedAccessToken
        this.encryptedRefreshToken = encryptedRefreshToken
        this.accessTokenExpiresAt = accessTokenExpiresAt
        this.scope = scope
    }

    /** (재)연동 — 토큰과 함께 연동 수행자를 갱신한다. 다른 ADMIN이 재연동하면 connectedBy가 바뀐다. */
    fun reconnect(
        connectedByUserId: String,
        encryptedAccessToken: String,
        encryptedRefreshToken: String?,
        accessTokenExpiresAt: Instant?,
        scope: String?,
    ) {
        this.connectedByUserId = connectedByUserId
        updateTokens(encryptedAccessToken, encryptedRefreshToken, accessTokenExpiresAt, scope)
    }

    /** 만료 시각이 없으면(장기 토큰) 만료로 보지 않는다. 있으면 leeway를 더한 현재 시각이 만료 시각 이상이면 만료. */
    fun isAccessTokenExpired(now: Instant, leewaySeconds: Long): Boolean {
        val expiresAt = accessTokenExpiresAt ?: return false
        return !now.plusSeconds(leewaySeconds).isBefore(expiresAt)
    }

    companion object {
        fun create(
            workspaceId: String,
            provider: ToolProvider,
            connectedByUserId: String,
            encryptedAccessToken: String,
            encryptedRefreshToken: String?,
            accessTokenExpiresAt: Instant?,
            scope: String?,
        ): ToolConnection {
            require(encryptedAccessToken.isNotBlank()) { "access token은 비어 있을 수 없습니다." }
            return ToolConnection(
                null, workspaceId, provider, connectedByUserId, encryptedAccessToken, encryptedRefreshToken,
                accessTokenExpiresAt, scope, null, null,
            )
        }

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
        fun restore(
            id: String,
            workspaceId: String,
            provider: ToolProvider,
            connectedByUserId: String,
            encryptedAccessToken: String,
            encryptedRefreshToken: String?,
            accessTokenExpiresAt: Instant?,
            scope: String?,
            createdAt: Instant,
            updatedAt: Instant,
        ): ToolConnection = ToolConnection(
            id, workspaceId, provider, connectedByUserId, encryptedAccessToken, encryptedRefreshToken,
            accessTokenExpiresAt, scope, createdAt, updatedAt,
        )
    }
}
