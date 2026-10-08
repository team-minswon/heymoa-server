package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.domain.AgentDelegationUsage
import com.heymoa.agentdelegation.domain.AgentDelegationUsageOutcome
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/**
 * 외부 에이전트 요청 흔적의 JPA 매핑이다. 쓰고 나면 바뀌지 않아 감사 기반 클래스를 쓰지 않고 `reflect` 도 없다.
 * 시각은 상한 판정과 같은 시계([occurredAt])로 찍는다.
 */
@Entity
@Table(name = "agent_delegation_usages")
class AgentDelegationUsageEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false)
    val delegationId: String,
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

    fun toDomain(): AgentDelegationUsage = AgentDelegationUsage(
        delegationId = delegationId,
        toolName = toolName,
        outcome = outcome,
        resultCount = resultCount,
        durationMs = durationMs,
        occurredAt = occurredAt,
        id = requireNotNull(id) { "저장되지 않은 사용 내역 엔티티는 도메인 모델로 옮길 수 없습니다" },
    )

    companion object {
        fun from(usage: AgentDelegationUsage): AgentDelegationUsageEntity = AgentDelegationUsageEntity(
            usage.delegationId,
            usage.toolName,
            usage.outcome,
            usage.resultCount,
            usage.durationMs,
            usage.occurredAt,
        )
    }
}
