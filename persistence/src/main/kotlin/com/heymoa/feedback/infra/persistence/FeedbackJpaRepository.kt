package com.heymoa.feedback.infra.persistence

import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query

interface FeedbackJpaRepository : JpaRepository<FeedbackEntity, String> {
    fun findByUserIdOrderByIdDesc(userId: String, pageable: Pageable): List<FeedbackEntity>

    /**
     * 읽음 시각은 앱이 아니라 **DB 시계**로 적는다. 운영자도 DB 에서 `answered_at` 을 넣으니 같은 시계끼리 비교된다 —
     * 앱 시계가 앞서 미래 시각이 적히면 그 사이 고친 답변이 읽음으로 남는다. 그래도 `answered_at` 이 DB 의 지금보다
     * 늦게 들어와 있으면 그 값을 써서 `answer_seen_at >= answered_at` 판정을 세운다.
     */
    @Modifying
    @Query(
        value = "UPDATE feedbacks SET answer_seen_at = GREATEST(now(), answered_at) " +
            "WHERE user_id = :userId AND answered_at IS NOT NULL " +
            "AND (answer_seen_at IS NULL OR answer_seen_at < answered_at)",
        nativeQuery = true,
    )
    fun markAnswersSeen(userId: String): Int
}
