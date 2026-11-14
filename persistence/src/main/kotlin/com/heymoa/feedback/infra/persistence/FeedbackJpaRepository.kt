package com.heymoa.feedback.infra.persistence

import jakarta.persistence.LockModeType
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query

interface FeedbackJpaRepository : JpaRepository<FeedbackEntity, String> {
    fun findByUserIdOrderByIdDesc(userId: String, pageable: Pageable): List<FeedbackEntity>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from FeedbackEntity f where f.id = :id")
    fun findByIdForUpdate(id: String): FeedbackEntity?

    /**
     * 읽음 시각은 앱이 아니라 **DB 시계**로 적는다. 운영자도 DB 에서 `answered_at` 을 넣으니 같은 시계끼리 비교된다 —
     * 앱 시계가 앞서 미래 시각이 적히면 그 사이 고친 답변이 읽음으로 남는다. 같은 이유로 `answered_at` 이 미래로
     * 잘못 들어와 있어도 그 값을 읽음 시각으로 끌어오지 않는다 — 그 답은 그 시각이 지나야 읽음이 된다.
     */
    @Modifying
    @Query(
        value = "UPDATE feedbacks SET answer_seen_at = clock_timestamp() " +
            "WHERE user_id = :userId AND answered_at IS NOT NULL " +
            "AND (answer_seen_at IS NULL OR answer_seen_at < answered_at)",
        nativeQuery = true,
    )
    fun markAnswersSeen(userId: String): Int

    /**
     * 잠금을 기다린 뒤 실제 갱신 시각을 적습니다. 트랜잭션·문장 시작 시각이면 그사이의 읽음 처리보다 과거가 됩니다.
     * 영속성 컨텍스트를 비워 뒤이은 조회가 고친 행을 읽게 합니다.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
        value = "UPDATE feedbacks SET answer = :answer, answered_at = clock_timestamp(), " +
            "updated_at = clock_timestamp() WHERE id = :id",
        nativeQuery = true,
    )
    fun registerAnswer(id: String, answer: String): Int
}
