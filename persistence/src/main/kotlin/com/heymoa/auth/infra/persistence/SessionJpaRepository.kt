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

    // token과 OR로 묶지 않는다. OR는 두 유니크 인덱스 중 어느 쪽도 제대로 못 타고,
    // 호출부가 "현재 토큰인가 직전 토큰인가"로 갈라져야 회전과 유예를 구분할 수 있다.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        """
        select s
        from Session s
        where s.previousToken = :previousToken
        """,
    )
    fun findByPreviousTokenForUpdate(previousToken: String): Session?
}
