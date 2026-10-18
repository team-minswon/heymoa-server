package com.heymoa.feedback.infra.persistence

import com.heymoa.feedback.application.FeedbackRepository
import com.heymoa.feedback.domain.Feedback
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
class FeedbackRepositoryImpl(private val feedbackJpaRepository: FeedbackJpaRepository) : FeedbackRepository {
    override fun save(feedback: Feedback): Feedback =
        feedbackJpaRepository.save(FeedbackEntity.from(feedback)).toDomain()

    /** id 는 TSID 라 시간순이다. 그래서 id 내림차순이 곧 최신순이다. */
    override fun findRecentByUserId(userId: String, limit: Int): List<Feedback> =
        feedbackJpaRepository.findByUserIdOrderByIdDesc(userId, PageRequest.of(0, limit)).map { it.toDomain() }

    override fun markAnswersSeen(userId: String, now: Instant): Int = feedbackJpaRepository.markAnswersSeen(userId, now)
}
