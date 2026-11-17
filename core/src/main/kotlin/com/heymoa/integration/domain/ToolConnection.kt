package com.heymoa.integration.domain

import com.heymoa.shared.domain.ToolProvider
import java.time.Instant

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
