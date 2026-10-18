package com.heymoa.feedback.application

import com.heymoa.feedback.application.exception.FeedbackRateLimitedException
import com.heymoa.feedback.domain.Feedback
import com.heymoa.feedback.domain.FeedbackKind
import com.heymoa.user.application.UserRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateFeedbackService(
    private val feedbackRepository: FeedbackRepository,
    private val rateLimit: FeedbackRateLimitPort,
    private val userRepository: UserRepository,
) {
    /**
     * **이 로그 한 줄만 규칙(logging)의 예외다.** 운영자가 Slack 에서 바로 읽도록 보낸 사람 이름과 본문을 싣는다(APP-1174 에서
     * 요청자가 정함). 알림(Grafana → Slack)이 `문의 접수 완료` 문구와 `kind=` 키를 읽으니 바꾸면 규칙도 같이 고친다.
     * 본문은 한 줄로 접어 싣는다 — 줄바꿈이 있으면 Loki 에서 줄이 갈린다.
     */
    @Transactional
    operator fun invoke(userId: String, kind: FeedbackKind, message: String): Feedback {
        if (!rateLimit.trySubmit(userId, Feedback.MAX_PER_WINDOW, Feedback.RATE_WINDOW)) {
            throw FeedbackRateLimitedException()
        }
        val saved = feedbackRepository.save(Feedback.receive(userId, kind, message.trim()))
        log.info(
            "문의 접수 완료: feedbackId={}, userId={}, kind={}, userName={}, message={}",
            saved.id,
            userId,
            kind,
            userRepository.findById(userId)?.name,
            saved.message.replace(WHITESPACE, " "),
        )
        return saved
    }

    private companion object {
        val log = LoggerFactory.getLogger(CreateFeedbackService::class.java)
        val WHITESPACE = Regex("\\s+")
    }
}
