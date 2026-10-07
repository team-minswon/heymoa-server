package com.heymoa.agentdelegation.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Duration
import java.time.Instant

/**
 * 팀원이 외부 에이전트에게 워크스페이스 하나를 맡긴 것(PRO-54).
 *
 * 위임은 새 권한을 만들지 않는다 — 에이전트가 읽는 범위는 맡긴 사람의 그 시점 권한을 넘지 못한다. 그래서
 * 여기엔 「누가 어느 워크스페이스를」만 있고, 무엇을 읽을 수 있는지는 요청마다 멤버십으로 다시 판정한다.
 *
 * 무엇으로 증명하는지는 [AgentCredential] 이 따로 진다. 2단계 OAuth 토큰도 같은 위임에 묶이므로, 회수와
 * 만료는 자격이 아니라 여기서 판정한다.
 */
@Entity
@Table(name = "agent_delegations")
class AgentDelegation private constructor(
    @Column(length = 13, nullable = false, updatable = false)
    val userId: String,
    @Column(length = 13, nullable = false, updatable = false)
    val workspaceId: String,
    @Column(length = MAX_NAME_LENGTH, nullable = false)
    val name: String,
    expiresAt: Instant,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    /** 화면의 「최근 사용」. 쓴 적이 없으면 null 이다. [TOUCH_INTERVAL] 보다 촘촘하게는 갱신하지 않는다. */
    var lastUsedAt: Instant? = null
        protected set

    /** 이 시각부터 만료다. 쓸 때마다 [IDLE_EXPIRY] 만큼 뒤로 밀린다. */
    @Column(nullable = false)
    var expiresAt: Instant = expiresAt
        protected set

    var revokedAt: Instant? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(length = 32)
    var revokeReason: AgentDelegationRevokeReason? = null
        protected set

    fun status(now: Instant): AgentDelegationStatus = AgentDelegationStatus.of(revokedAt, expiresAt, now)

    fun isActive(now: Instant): Boolean = status(now) == AgentDelegationStatus.ACTIVE

    /** 이미 회수됐으면 처음 사유를 그대로 둔다 — 본인이 회수한 뒤 떠나도 「본인 회수」로 남는다. */
    fun revoke(reason: AgentDelegationRevokeReason, now: Instant) {
        if (revokedAt != null) return
        revokedAt = now
        revokeReason = reason
    }

    /**
     * 썼다고 기록하고 만료를 뒤로 민다. 요청마다 행을 쓰지 않도록 [TOUCH_INTERVAL] 안의 두 번째부터는 아무것도
     * 안 한다 — 그 대가로 만료가 최대 그만큼 일찍 온다. 90일 앞에서 한 시간이라 무시한다.
     */
    fun touch(now: Instant) {
        val last = lastUsedAt
        if (last != null && now.isBefore(last.plus(TOUCH_INTERVAL))) return
        lastUsedAt = now
        expiresAt = now.plus(IDLE_EXPIRY)
    }

    companion object {
        const val MAX_NAME_LENGTH = 50

        /** 마지막 사용 뒤 이만큼 안 쓰면 만료다(APP-801, 사용자 결정). 쓴 적이 없으면 만든 시각부터 센다. */
        val IDLE_EXPIRY: Duration = Duration.ofDays(90)

        val TOUCH_INTERVAL: Duration = Duration.ofHours(1)

        fun create(userId: String, workspaceId: String, name: String, now: Instant): AgentDelegation {
            val trimmed = name.trim()
            require(trimmed.isNotEmpty() && trimmed.length <= MAX_NAME_LENGTH)
            return AgentDelegation(userId, workspaceId, trimmed, now.plus(IDLE_EXPIRY))
        }
    }
}

enum class AgentDelegationStatus {
    ACTIVE,
    EXPIRED,
    REVOKED,
    ;

    companion object {
        /** 회수가 만료보다 앞선다 — 회수한 뒤 만료 시각이 지나도 「회수됨」으로 보인다. */
        fun of(revokedAt: Instant?, expiresAt: Instant, now: Instant): AgentDelegationStatus = when {
            revokedAt != null -> REVOKED
            !now.isBefore(expiresAt) -> EXPIRED
            else -> ACTIVE
        }
    }
}

enum class AgentDelegationRevokeReason {
    /** 맡긴 사람이 연결 화면에서 끊었다. */
    USER,

    /** 맡긴 사람이 워크스페이스를 떠났거나 내보내졌다. */
    MEMBERSHIP_ENDED,

    /**
     * 이미 바뀐 OAuth refresh 토큰이 다시 왔다(APP-887). 새어 나간 토큰을 누가 쓴 것일 수 있어 그 연결을 끊는다 — 빼낸
     * 쪽과 원래 에이전트 중 한쪽은 옛 토큰을 쓰게 된다.
     */
    REFRESH_TOKEN_REUSED,

    /** 워크스페이스 ADMIN 이 외부 에이전트 연결을 껐다(APP-939). 다시 켜도 되살리지 않는다. */
    AGENT_ACCESS_DISABLED,
}
