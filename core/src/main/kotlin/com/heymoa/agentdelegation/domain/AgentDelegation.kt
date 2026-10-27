package com.heymoa.agentdelegation.domain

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
 *
 * 순수 도메인 모델이다 — JPA 를 모른다. 매핑은 영속 모듈의 `AgentDelegationEntity` 가 한다(APP-999). [id] 는 저장 전에는
 * null 이고 [createdAt]·[updatedAt] 은 저장 전에는 [Instant.EPOCH] 이다. 상태를 바꾼 뒤에는 `save` 를 부른다.
 */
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
    /**
     * 무엇으로 증명하는 연결인가. 자격([AgentCredential])과 같은 값이지만 회수하면 자격 행을 지우므로(APP-1420) 목록이 끊긴 연결의
     * 종류를 보이려고 여기 둔다. 한 번 정하면 바뀌지 않는다.
     */
    val credentialKind: AgentCredentialKind,
    /**
     * 에이전트가 맡긴 사람 이름으로 할 일을 만들고 고쳐도 되는가(APP-1461). 연결할 때 사람이 고르고 바뀌지 않는다 — 바꾸려면
     * 새로 연결한다. 허용해도 읽기·쓰기 범위는 맡긴 사람의 그 시점 권한을 넘지 못한다.
     */
    val allowsTaskChanges: Boolean,
) {
    /** 화면의 「최근 사용」. 쓴 적이 없으면 null 이다. [TOUCH_INTERVAL] 보다 촘촘하게는 갱신하지 않는다. */
    var lastUsedAt: Instant? = lastUsedAt
        private set

    /** 이 시각부터 만료다. 쓸 때마다 [IDLE_EXPIRY] 만큼 뒤로 밀린다. */
    var expiresAt: Instant = expiresAt
        private set

    var revokedAt: Instant? = revokedAt
        private set

    var revokeReason: AgentDelegationRevokeReason? = revokeReason
        private set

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

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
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

    /** 워크스페이스 ADMIN 이 이 연결 하나를 끊었다(APP-940). 누가 끊었는지는 남기지 않는다 — 로그에만 있다. */
    ADMIN,
}
