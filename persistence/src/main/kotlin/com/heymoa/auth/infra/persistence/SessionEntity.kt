package com.heymoa.auth.infra.persistence

import com.heymoa.auth.domain.Session
import com.heymoa.common.infra.persistence.AuditableJpaEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/** 세션의 JPA 매핑이다. 규칙은 도메인 모델 [Session] 이 갖고, 여기는 열과 id 부여만 안다. */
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

    // 아래 두 열은 2차에서 함께 지운다. 그때까지 스키마 검증(`ddl-auto: validate`)이 통과하도록 매핑만 남긴다.
    // 코드가 쓰지 않아 도메인 모델에는 없다.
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

    /** 도메인 모델에서 바뀔 수 있는 값만 옮긴다. 토큰·직전 토큰은 처음 저장할 때만 쓰인다. */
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
