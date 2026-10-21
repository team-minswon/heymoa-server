package com.heymoa.auth.infra.persistence

import com.heymoa.auth.domain.DesktopAuthFlow
import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.shared.domain.Language
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/** 데스크톱 인증 흐름의 JPA 매핑이다. 규칙은 도메인 모델 [DesktopAuthFlow] 이 갖고, 여기는 열과 id 부여만 안다. */
@Entity
@Table(name = "desktop_auth_flows")
class DesktopAuthFlowEntity private constructor(
    @Column(nullable = false, unique = true, length = 64) val ticketHash: String,
    @Column(nullable = false, length = 128) val state: String,
    @Column(length = 43) val codeChallenge: String?,
    @Column(length = 13) val workspaceId: String?,
    @Column(length = 32) val provider: String?,
    @Column(length = 2) val language: String?,
    @Column(nullable = false) val expiresAt: Instant,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(nullable = false, length = 32)
    var phase: String = "STARTED"
        protected set

    @Column(length = 13)
    var userId: String? = null
        protected set

    @Column(unique = true, length = 64)
    var codeHash: String? = null
        protected set

    @Column(unique = true, length = 64)
    var providerStateHash: String? = null
        protected set

    /** 도메인 모델에서 바뀔 수 있는 값만 옮긴다. 나머지는 처음 저장할 때만 쓰인다. */
    fun reflect(flow: DesktopAuthFlow) {
        phase = flow.phase
        userId = flow.userId
        codeHash = flow.codeHash
        providerStateHash = flow.providerStateHash
    }

    fun toDomain(): DesktopAuthFlow = DesktopAuthFlow.restore(
        id = requireNotNull(id) { "저장되지 않은 데스크톱 인증 흐름 엔티티는 도메인 모델로 옮길 수 없습니다" },
        ticketHash = ticketHash,
        state = state,
        codeChallenge = codeChallenge,
        workspaceId = workspaceId,
        provider = provider,
        language = language?.let(Language::of),
        userId = userId,
        expiresAt = expiresAt,
        phase = phase,
        codeHash = codeHash,
        providerStateHash = providerStateHash,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    companion object {
        fun from(flow: DesktopAuthFlow): DesktopAuthFlowEntity = DesktopAuthFlowEntity(
            flow.ticketHash,
            flow.state,
            flow.codeChallenge,
            flow.workspaceId,
            flow.provider,
            flow.language?.code,
            flow.expiresAt,
        ).also { it.reflect(flow) }
    }
}
