package com.heymoa.feedback.application

import com.heymoa.feedback.domain.Feedback
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class ListMyFeedbacksService(private val feedbackRepository: FeedbackRepository) {
    /** 내 문의 최신 [LIMIT] 건. 사람이 손으로 답하는 양이라 커서를 두지 않는다. */
    @Transactional(readOnly = true)
    operator fun invoke(userId: String): List<Feedback> = feedbackRepository.findRecentByUserId(userId, LIMIT)

    companion object {
        const val LIMIT = 50
    }
}
