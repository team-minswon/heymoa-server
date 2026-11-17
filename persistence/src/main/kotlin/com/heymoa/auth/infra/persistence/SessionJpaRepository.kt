package com.heymoa.auth.infra.persistence

import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query

interface SessionJpaRepository : JpaRepository<SessionEntity, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        """
        select s
        from SessionEntity s
        where s.token = :token
        """,
    )
    fun findByTokenForUpdate(token: String): SessionEntity?

    // token과 OR로 묶지 않습니다. OR는 두 유니크 인덱스 중 어느 쪽도 제대로 못 탑니다.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        """
        select s
        from SessionEntity s
        where s.previousToken = :previousToken
        """,
    )
    fun findByPreviousTokenForUpdate(previousToken: String): SessionEntity?

    @Modifying
    @Query(
        value = "update sessions set revoked_at = :now where user_id = :userId and revoked_at is null",
        nativeQuery = true,
    )
    fun revokeAllByUserId(userId: String, now: java.time.Instant): Int
}
