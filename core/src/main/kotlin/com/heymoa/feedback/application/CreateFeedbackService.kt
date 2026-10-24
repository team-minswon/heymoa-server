package com.heymoa.feedback.application

import com.heymoa.feedback.application.exception.FeedbackRateLimitedException
import com.heymoa.feedback.domain.Feedback
import com.heymoa.feedback.domain.FeedbackKind
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateFeedbackService(
    private val feedbackRepository: FeedbackRepository,
    private val rateLimit: FeedbackRateLimitPort,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 알림(Grafana → Slack)이 `문의 접수 완료` 문구와 `kind=` 키를 읽는다. 보낸 사람 이름과 본문은 싣지 않는다 — 처리방침이 문의
     * 기록을 따로 보관 기한으로 다루는데 로그에 남으면 그 기한 밖에 남는다(APP-1420). 운영자는 `feedbackId` 로 관리 API 에서 읽는다.
     */
    @Transactional
    operator fun invoke(userId: String, kind: FeedbackKind, message: String): Feedback {
        if (!rateLimit.trySubmit(userId, Feedback.MAX_PER_WINDOW, Feedback.RATE_WINDOW)) {
            throw FeedbackRateLimitedException()
        }
        val saved = feedbackRepository.save(Feedback.receive(userId, kind, message.trim()))
        log.info(
            "문의 접수 완료: feedbackId={}, userId={}, kind={}, messageLength={}",
            saved.id,
            userId,
            kind,
            saved.message.length,
        )
        return saved
    }
}
