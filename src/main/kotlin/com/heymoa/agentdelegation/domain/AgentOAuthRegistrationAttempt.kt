package com.heymoa.agentdelegation.domain

import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/**
 * 외부 에이전트 클라이언트 자체 등록 시도 하나(APP-885). 상한을 세려고만 남기고, 하루가 지나면 정리 스케줄러가 지운다.
 *
 * 쓰고 나면 바뀌지 않아 [com.heymoa.common.infra.persistence.AuditableEntity] 를 쓰지 않는다.
 */
@Entity
@Table(name = "agent_oauth_registration_attempts")
class AgentOAuthRegistrationAttempt(
    @Column(length = 45, nullable = false, updatable = false)
    val ip: String,
    @Column(nullable = false, updatable = false)
    val attemptedAt: Instant,
) {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null
}
