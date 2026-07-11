package com.heymoa.auth.infra.persistence

import com.heymoa.auth.domain.Session
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface SessionJpaRepository : JpaRepository<Session, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        """
        select s
        from Session s
        where s.token = :token
        """,
    )
    fun findByTokenForUpdate(token: String): Session?
}
