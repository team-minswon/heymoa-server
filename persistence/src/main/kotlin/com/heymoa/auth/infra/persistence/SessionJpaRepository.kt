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

    // token과 OR로 묶지 않는다. OR는 두 유니크 인덱스 중 어느 쪽도 제대로 못 타고,
    // 호출부가 "현재 토큰인가 직전 토큰인가"로 갈라져야 회전과 유예를 구분할 수 있다.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        """
        select s
        from SessionEntity s
        where s.previousToken = :previousToken
        """,
    )
    fun findByPreviousTokenForUpdate(previousToken: String): SessionEntity?

    // refresh 의 비관적 락과 같은 행 잠금을 UPDATE 가 잡으므로, 동시에 돌던 refresh 가 폐기를 null 로 되돌리지 못한다
    @Modifying
    @Query(
        value = "update sessions set revoked_at = :now where user_id = :userId and revoked_at is null",
        nativeQuery = true,
    )
    fun revokeAllByUserId(userId: String, now: java.time.Instant): Int
}
