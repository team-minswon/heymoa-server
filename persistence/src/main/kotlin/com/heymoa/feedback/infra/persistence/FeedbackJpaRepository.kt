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

    @Modifying
    @Query(
        value = "UPDATE feedbacks SET answer_seen_at = clock_timestamp() " +
            "WHERE user_id = :userId AND answered_at IS NOT NULL " +
            "AND (answer_seen_at IS NULL OR answer_seen_at < answered_at)",
        nativeQuery = true,
    )
    fun markAnswersSeen(userId: String): Int

    /** 잠금을 기다린 뒤의 실제 시각을 적습니다. 트랜잭션·문장 시작 시각이면 그사이의 읽음 처리보다 과거가 됩니다. 영속성 컨텍스트를 비워 뒤 조회가 고친 행을 읽게 합니다. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
        value = "UPDATE feedbacks SET answer = :answer, answered_at = clock_timestamp(), " +
            "updated_at = clock_timestamp() WHERE id = :id",
        nativeQuery = true,
    )
    fun registerAnswer(id: String, answer: String): Int
}
