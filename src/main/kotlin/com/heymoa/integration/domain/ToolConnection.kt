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
            name = "uq_tool_connections_user_provider",
            columnNames = ["user_id", "provider"],
        ),
    ],
)
class ToolConnection private constructor(
    @Column(name = "user_id", length = 13, nullable = false)
    val userId: String,
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    val provider: ToolProvider,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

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
        require(userId.length == 13) { "유저 ID는 13자리여야 합니다." }
    }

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

    /** 만료 시각이 없으면(장기 토큰) 만료로 보지 않는다. 있으면 leeway를 더한 현재 시각이 만료 시각 이상이면 만료. */
    fun isAccessTokenExpired(now: Instant, leewaySeconds: Long): Boolean {
        val expiresAt = accessTokenExpiresAt ?: return false
        return !now.plusSeconds(leewaySeconds).isBefore(expiresAt)
    }

    companion object {
        fun create(
            userId: String,
            provider: ToolProvider,
            encryptedAccessToken: String,
            encryptedRefreshToken: String?,
            accessTokenExpiresAt: Instant?,
            scope: String?,
        ): ToolConnection = ToolConnection(userId, provider).apply {
            updateTokens(encryptedAccessToken, encryptedRefreshToken, accessTokenExpiresAt, scope)
        }
    }
}
