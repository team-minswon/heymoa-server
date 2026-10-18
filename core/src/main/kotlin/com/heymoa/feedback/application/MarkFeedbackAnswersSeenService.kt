package com.heymoa.feedback.application

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class MarkFeedbackAnswersSeenService(private val feedbackRepository: FeedbackRepository, private val clock: Clock) {
    /**
     * 내 문의 중 답변이 있고 안 읽은 것을 전부 읽음으로 한다. 멱등이다(다시 부르면 0건). 남의 문의는 건드리지 않는다.
     * 로그에는 사용자와 개수만 싣는다 — 문의 본문·이름은 싣지 않는다.
     */
    @Transactional
    operator fun invoke(userId: String): Int {
        val count = feedbackRepository.markAnswersSeen(userId, clock.instant())
        if (count > 0) log.info("문의 답변 읽음 처리: userId={}, count={}", userId, count)
        return count
    }

    private companion object {
        val log = LoggerFactory.getLogger(MarkFeedbackAnswersSeenService::class.java)
    }
}
