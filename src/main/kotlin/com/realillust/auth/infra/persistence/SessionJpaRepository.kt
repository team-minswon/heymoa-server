package com.realillust.auth.infra.persistence

import com.realillust.auth.domain.Session
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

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
}
