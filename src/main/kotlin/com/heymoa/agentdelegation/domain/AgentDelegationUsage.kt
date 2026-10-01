package com.heymoa.agentdelegation.domain

import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/**
 * 외부 에이전트 요청 하나의 흔적. 본문은 없다 — 무엇을 물었고 무엇을 받았는지는 남기지 않고, 어느 도구를
 * 몇 건 돌려줬는지만 남긴다.
 *
 * 쓰고 나면 바뀌지 않아 [com.heymoa.common.infra.persistence.AuditableEntity] 를 쓰지 않는다. 시각은 상한 판정과
 * 같은 시계([occurredAt])로 찍는다.
 */
@Entity
@Table(name = "agent_delegation_usages")
class AgentDelegationUsage(
    @Column(length = 13, nullable = false, updatable = false)
    val delegationId: String,
    /** 도구 호출이 아니면(연결 확인·도구 목록) null 이다. */
    @Column(length = 64, updatable = false)
    val toolName: String?,
    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false, updatable = false)
    val outcome: AgentDelegationUsageOutcome,
    @Column(updatable = false)
    val resultCount: Int?,
    @Column(nullable = false, updatable = false)
    val durationMs: Long,
    @Column(nullable = false, updatable = false)
    val occurredAt: Instant,
) {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null
}

enum class AgentDelegationUsageOutcome { SUCCEEDED, FAILED }
