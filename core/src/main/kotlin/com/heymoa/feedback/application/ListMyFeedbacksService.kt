package com.heymoa.feedback.application

import com.heymoa.feedback.domain.Feedback
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class ListMyFeedbacksService(private val feedbackRepository: FeedbackRepository) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String): List<Feedback> = feedbackRepository.findRecentByUserId(userId, LIMIT)

    companion object {
        const val LIMIT = 50
    }
}
