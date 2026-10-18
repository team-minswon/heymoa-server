package com.heymoa.feedback.infra.persistence

import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.time.Instant

interface FeedbackJpaRepository : JpaRepository<FeedbackEntity, String> {
    fun findByUserIdOrderByIdDesc(userId: String, pageable: Pageable): List<FeedbackEntity>

    /**
     * 읽음 시각이 답변 시각보다 앞서지 않게 둘 중 늦은 쪽을 쓴다 — 운영자가 넣은 `answered_at` 이 앱 시계보다 앞서도
     * `answer_seen_at >= answered_at` 판정이 선다.
     */
    @Modifying
    @Query(
        "update FeedbackEntity f set f.answerSeenAt = " +
            "case when f.answeredAt > :now then f.answeredAt else :now end " +
            "where f.userId = :userId and f.answeredAt is not null " +
            "and (f.answerSeenAt is null or f.answerSeenAt < f.answeredAt)",
    )
    fun markAnswersSeen(userId: String, now: Instant): Int
}
