package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.domain.AgentOAuthRegistrationAttempt
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/** 클라이언트 자체 등록 시도의 JPA 매핑이다. 쓰고 나면 바뀌지 않아 감사 기반 클래스를 쓰지 않고 `reflect` 도 없다. */
@Entity
@Table(name = "agent_oauth_registration_attempts")
class AgentOAuthRegistrationAttemptEntity private constructor(
    @Column(length = 45, nullable = false, updatable = false)
    val ip: String,
    @Column(nullable = false, updatable = false)
    val attemptedAt: Instant,
) {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    fun toDomain(): AgentOAuthRegistrationAttempt = AgentOAuthRegistrationAttempt(
        ip = ip,
        attemptedAt = attemptedAt,
        id = requireNotNull(id) { "저장되지 않은 등록 시도 엔티티는 도메인 모델로 옮길 수 없습니다" },
    )

    companion object {
        fun from(attempt: AgentOAuthRegistrationAttempt): AgentOAuthRegistrationAttemptEntity =
            AgentOAuthRegistrationAttemptEntity(attempt.ip, attempt.attemptedAt)
    }
}
