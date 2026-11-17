package com.heymoa.integration.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.integration.domain.ToolConnection
import com.heymoa.shared.domain.ToolProvider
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
class ToolConnectionEntity private constructor(
    @Column(name = "workspace_id", length = 13, nullable = false)
    val workspaceId: String,
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    val provider: ToolProvider,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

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

    fun reflect(connection: ToolConnection) {
        connectedByUserId = connection.connectedByUserId
        encryptedAccessToken = connection.encryptedAccessToken
        encryptedRefreshToken = connection.encryptedRefreshToken
        accessTokenExpiresAt = connection.accessTokenExpiresAt
        scope = connection.scope
    }

    fun toDomain(): ToolConnection = ToolConnection.restore(
        id = requireNotNull(id) { "저장되지 않은 도구 연결 엔티티는 도메인 모델로 옮길 수 없습니다" },
        workspaceId = workspaceId,
        provider = provider,
        connectedByUserId = connectedByUserId,
        encryptedAccessToken = encryptedAccessToken,
        encryptedRefreshToken = encryptedRefreshToken,
        accessTokenExpiresAt = accessTokenExpiresAt,
        scope = scope,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    companion object {
        fun from(connection: ToolConnection): ToolConnectionEntity =
            ToolConnectionEntity(connection.workspaceId, connection.provider).also { it.reflect(connection) }
    }
}
