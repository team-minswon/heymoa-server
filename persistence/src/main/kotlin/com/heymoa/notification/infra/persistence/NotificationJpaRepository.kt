package com.heymoa.notification.infra.persistence

import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface NotificationJpaRepository : JpaRepository<NotificationEntity, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select n from NotificationEntity n where n.id = :id")
    fun findByIdForUpdate(@Param("id") id: String): NotificationEntity?

    /** 감사 리스너를 거치지 않는 벌크 갱신이라 `updatedAt` 을 직접 쓴다. */
    @Modifying
    @Query(
        "update NotificationEntity n set n.readAt = :now, n.updatedAt = :now " +
            "where n.userId = :userId and n.readAt is null and n.createdAt <= :upTo",
    )
    fun markAllRead(@Param("userId") userId: String, @Param("upTo") upTo: Instant, @Param("now") now: Instant): Int
}
