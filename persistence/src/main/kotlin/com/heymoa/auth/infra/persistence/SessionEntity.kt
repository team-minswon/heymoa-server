package com.heymoa.auth.infra.persistence

import com.heymoa.auth.domain.Session
import com.heymoa.common.infra.persistence.AuditableJpaEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "sessions")
class SessionEntity private constructor(
    @Column(nullable = false)
    val userId: String,
    @Column(nullable = false, unique = true)
    val token: String,
    expiresAt: Instant,
    @Column
    val previousToken: String?,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(nullable = false)
    var expiresAt: Instant = expiresAt
        protected set

    @Column
    var revokedAt: Instant? = null
        protected set

    // 아래 두 열은 코드가 쓰지 않지만 스키마 검증(`ddl-auto: validate`)이 통과하도록 매핑만 남깁니다.
    @Column
    var previousTokenExpiresAt: Instant? = null
        protected set

    @Column
    var previousTokenHealUntil: Instant? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var ipAddress: String? = null
        protected set

    @Column(columnDefinition = "TEXT")
    var userAgent: String? = null
        protected set

    fun reflect(session: Session) {
        expiresAt = session.expiresAt
        revokedAt = session.revokedAt
        ipAddress = session.ipAddress
        userAgent = session.userAgent
    }

    fun toDomain(): Session = Session.restore(
        id = requireNotNull(id) { "저장되지 않은 세션 엔티티는 도메인 모델로 옮길 수 없습니다" },
        userId = userId,
        token = token,
        expiresAt = expiresAt,
        revokedAt = revokedAt,
        previousToken = previousToken,
        ipAddress = ipAddress,
        userAgent = userAgent,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    companion object {
        fun from(session: Session): SessionEntity =
            SessionEntity(session.userId, session.token, session.expiresAt, session.previousToken)
                .also { it.reflect(session) }
    }
}
