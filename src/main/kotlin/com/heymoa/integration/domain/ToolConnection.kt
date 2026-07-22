package com.heymoa.integration.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import java.time.Instant

@Entity
@Table(
    name = "tool_connections",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uq_tool_connections_workspace_provider",
            columnNames = ["workspace_id", "provider"],
        ),
    ],
)
class ToolConnection private constructor(
    @Column(name = "workspace_id", length = 13, nullable = false)
    val workspaceId: String,
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    val provider: ToolProvider,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    /** 마지막으로 연동(또는 재연동)을 수행한 ADMIN — 상태 조회의 connectedBy 표시에 쓴다. */
    @Column(name = "connected_by_user_id", length = 13, nullable = false)
    var connectedByUserId: String = ""
        protected set

    @Column(name = "encrypted_access_token", columnDefinition = "TEXT", nullable = false)
    var encryptedAccessToken: String = ""
        protected set

    @Column(name = "encrypted_refresh_token", columnDefinition = "TEXT")
    var encryptedRefreshToken: String? = null
        protected set

    @Column(name = "access_token_expires_at")
    var accessTokenExpiresAt: Instant? = null
        protected set

    @Column(length = 500)
    var scope: String? = null
        protected set

    init {
        require(workspaceId.length == 13) { "워크스페이스 ID는 13자리여야 합니다." }
    }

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
        require(connectedByUserId.length == 13) { "유저 ID는 13자리여야 합니다." }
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
        ): ToolConnection = ToolConnection(workspaceId, provider).apply {
            reconnect(connectedByUserId, encryptedAccessToken, encryptedRefreshToken, accessTokenExpiresAt, scope)
        }
    }
}
