package com.heymoa.agentdelegation.domain

import java.time.Duration
import java.time.Instant

class AgentDelegation private constructor(
    val id: String?,
    val userId: String,
    val workspaceId: String,
    val name: String,
    expiresAt: Instant,
    lastUsedAt: Instant?,
    revokedAt: Instant?,
    revokeReason: AgentDelegationRevokeReason?,
    val createdAt: Instant,
    val updatedAt: Instant,
    val credentialKind: AgentCredentialKind,
    val allowsTaskChanges: Boolean,
) {
    var lastUsedAt: Instant? = lastUsedAt
        private set

    var expiresAt: Instant = expiresAt
        private set

    var revokedAt: Instant? = revokedAt
        private set

    var revokeReason: AgentDelegationRevokeReason? = revokeReason
        private set

    fun status(now: Instant): AgentDelegationStatus = AgentDelegationStatus.of(revokedAt, expiresAt, now)

    fun isActive(now: Instant): Boolean = status(now) == AgentDelegationStatus.ACTIVE

    fun revoke(reason: AgentDelegationRevokeReason, now: Instant) {
        if (revokedAt != null) return
        revokedAt = now
        revokeReason = reason
    }

    fun touch(now: Instant) {
        val last = lastUsedAt
        if (last != null && now.isBefore(last.plus(TOUCH_INTERVAL))) return
        lastUsedAt = now
        expiresAt = now.plus(IDLE_EXPIRY)
    }

    companion object {
        const val MAX_NAME_LENGTH = 50

        val IDLE_EXPIRY: Duration = Duration.ofDays(90)

        val TOUCH_INTERVAL: Duration = Duration.ofHours(1)

        fun create(
            userId: String,
            workspaceId: String,
            name: String,
            now: Instant,
            credentialKind: AgentCredentialKind,
            allowsTaskChanges: Boolean = false,
        ): AgentDelegation {
            val trimmed = name.trim()
            require(trimmed.isNotEmpty() && trimmed.length <= MAX_NAME_LENGTH)
            return AgentDelegation(
                null,
                userId,
                workspaceId,
                trimmed,
                now.plus(IDLE_EXPIRY),
                null,
                null,
                null,
                Instant.EPOCH,
                Instant.EPOCH,
                credentialKind,
                allowsTaskChanges,
            )
        }

        fun restore(
            id: String,
            userId: String,
            workspaceId: String,
            name: String,
            expiresAt: Instant,
            lastUsedAt: Instant?,
            revokedAt: Instant?,
            revokeReason: AgentDelegationRevokeReason?,
            createdAt: Instant,
            updatedAt: Instant,
            credentialKind: AgentCredentialKind,
            allowsTaskChanges: Boolean,
        ): AgentDelegation = AgentDelegation(
            id,
            userId,
            workspaceId,
            name,
            expiresAt,
            lastUsedAt,
            revokedAt,
            revokeReason,
            createdAt,
            updatedAt,
            credentialKind,
            allowsTaskChanges,
        )
    }
}

enum class AgentDelegationStatus {
    ACTIVE,
    EXPIRED,
    REVOKED,
    ;

    companion object {
        fun of(revokedAt: Instant?, expiresAt: Instant, now: Instant): AgentDelegationStatus = when {
            revokedAt != null -> REVOKED
            !now.isBefore(expiresAt) -> EXPIRED
            else -> ACTIVE
        }
    }
}

enum class AgentDelegationRevokeReason {
    USER,

    MEMBERSHIP_ENDED,

    REFRESH_TOKEN_REUSED,

    AGENT_ACCESS_DISABLED,

    ADMIN,
}
