package com.realillust.auth.infra.persistence

import com.realillust.auth.domain.Session
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface SessionJpaRepository : JpaRepository<Session, String> {
    fun findByToken(token: String): Session?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        """
        select s
        from Session s
        where s.token = :token
        """,
    )
    fun findByTokenForUpdate(
        @Param("token") token: String,
    ): Session?
}
