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

    /**
     * 같은 `(user_id, dedupe_key)` 가 있으면 0행이다. 유일 제약 위반을 예외로 받으면 부르는 트랜잭션(초대 생성)이 롤백 전용이 되므로
     * 충돌을 정상 결과로 돌려받는다.
     */
    @Modifying
    @Query(
        value = "insert into notifications " +
            "(id, user_id, type, resource_id, payload, dedupe_key, created_at, updated_at) " +
            "values (:id, :userId, :type, :resourceId, cast(:payload as jsonb), :dedupeKey, :now, :now) " +
            "on conflict (user_id, dedupe_key) do nothing",
        nativeQuery = true,
    )
    fun insertIfAbsent(
        @Param("id") id: String,
        @Param("userId") userId: String,
        @Param("type") type: String,
        @Param("resourceId") resourceId: String,
        @Param("payload") payload: String?,
        @Param("dedupeKey") dedupeKey: String?,
        @Param("now") now: Instant,
    ): Int

    /** 감사 리스너를 거치지 않는 벌크 갱신이라 `updatedAt` 을 직접 쓴다. */
    @Modifying
    @Query(
        "update NotificationEntity n set n.readAt = :now, n.updatedAt = :now " +
            "where n.userId = :userId and n.readAt is null and n.createdAt <= :upTo",
    )
    fun markAllRead(@Param("userId") userId: String, @Param("upTo") upTo: Instant, @Param("now") now: Instant): Int
}
