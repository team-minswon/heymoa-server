package com.realillust.auth.infra.persistence

import com.realillust.auth.domain.Session
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface SessionJpaRepository : JpaRepository<Session, Long> {
    fun findByRefreshTokenHash(refreshTokenHash: String): Session?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        """
        select s
        from Session s
        where s.refreshTokenHash = :refreshTokenHash
        """,
    )
    fun findByRefreshTokenHashForUpdate(
        @Param("refreshTokenHash") refreshTokenHash: String,
    ): Session?

    @Query(
        """
        select s
        from Session s
        where s.sessionFamilyId = :sessionFamilyId
          and s.expiresAt > :now
          and s.revokedAt is null
          and s.rotatedAt is null
        """,
    )
    fun findActiveBySessionFamilyId(
        @Param("sessionFamilyId") sessionFamilyId: String,
        @Param("now") now: Instant,
    ): List<Session>
}
