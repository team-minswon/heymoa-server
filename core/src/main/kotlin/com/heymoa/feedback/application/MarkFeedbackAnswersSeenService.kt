package com.heymoa.feedback.application

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class MarkFeedbackAnswersSeenService(private val feedbackRepository: FeedbackRepository) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String): Int {
        val count = feedbackRepository.markAnswersSeen(userId)
        if (count > 0) log.info("문의 답변 읽음 처리: userId={}, count={}", userId, count)
        return count
    }
}
