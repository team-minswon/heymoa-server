package com.heymoa.feedback.infra.persistence

import com.heymoa.feedback.application.FeedbackRepository
import com.heymoa.feedback.domain.Feedback
import org.springframework.data.domain.PageRequest
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class FeedbackRepositoryImpl(private val feedbackJpaRepository: FeedbackJpaRepository) : FeedbackRepository {
    override fun save(feedback: Feedback): Feedback =
        feedbackJpaRepository.save(FeedbackEntity.from(feedback)).toDomain()

    override fun findById(id: String): Feedback? = feedbackJpaRepository.findByIdOrNull(id)?.toDomain()

    override fun findByIdForUpdate(id: String): Feedback? = feedbackJpaRepository.findByIdForUpdate(id)?.toDomain()

    override fun registerAnswer(id: String, answer: String): Feedback? {
        if (feedbackJpaRepository.registerAnswer(id, answer) == 0) return null
        return findById(id)
    }

    /** id 는 TSID 라 시간순이다. 그래서 id 내림차순이 곧 최신순이다. */
    override fun findRecentByUserId(userId: String, limit: Int): List<Feedback> =
        feedbackJpaRepository.findByUserIdOrderByIdDesc(userId, PageRequest.of(0, limit)).map { it.toDomain() }

    override fun markAnswersSeen(userId: String): Int = feedbackJpaRepository.markAnswersSeen(userId)
}
