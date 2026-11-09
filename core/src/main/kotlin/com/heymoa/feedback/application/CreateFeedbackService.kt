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
     * 사용자 요청(APP-1522)에 따라 기존 Grafana → Slack 알림에 본문을 싣습니다. 저장 원문은 유지하고 알림 값만 단일 줄로
     * 이스케이프해 가짜 로그 줄과 Slack 특수 멘션을 막습니다. 알림이 읽는 접두·kind 키는 유지합니다.
     */
    @Transactional
    operator fun invoke(userId: String, kind: FeedbackKind, message: String): Feedback {
        if (!rateLimit.trySubmit(userId, Feedback.MAX_PER_WINDOW, Feedback.RATE_WINDOW)) {
            throw FeedbackRateLimitedException()
        }
        val saved = feedbackRepository.save(Feedback.receive(userId, kind, message.trim()))
        log.info(
            "문의 접수 완료: feedbackId={}, userId={}, kind={}, messageLength={}, message={}",
            saved.id,
            userId,
            kind,
            saved.message.length,
            alertMessage(saved.message),
        )
        return saved
    }

    private fun alertMessage(message: String): String = buildString {
        message.forEach { character ->
            when (character) {
                '\\' -> append("\\\\")

                '\n' -> append("\\n")

                '\r' -> append("\\r")

                '\t' -> append("\\t")

                '&' -> append("&amp;")

                '<' -> append("&lt;")

                '>' -> append("&gt;")

                else -> if (character.isISOControl() || character == '\u2028' || character == '\u2029') {
                    append("\\u").append(character.code.toString(16).padStart(4, '0'))
                } else {
                    append(character)
                }
            }
        }
    }
}
