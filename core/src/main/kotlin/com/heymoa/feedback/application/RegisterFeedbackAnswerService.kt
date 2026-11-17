package com.heymoa.feedback.application

import com.heymoa.feedback.application.exception.FeedbackNotFoundException
import com.heymoa.feedback.domain.Feedback
import com.heymoa.feedback.domain.FeedbackOutboxEvent
import com.heymoa.notification.domain.NotificationKind
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.application.event.NotificationRequested
import com.heymoa.user.application.OperatorAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class RegisterFeedbackAnswerService(
    private val feedbackRepository: FeedbackRepository,
    private val operators: OperatorAccessHandler,
    private val outbox: OutboxEventRepository,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(operatorUserId: String, feedbackId: String, answer: String, renotify: Boolean): Result {
        operators.require(operatorUserId)
        val before = feedbackRepository.findByIdForUpdate(feedbackId) ?: throw FeedbackNotFoundException()
        val saved = feedbackRepository.registerAnswer(feedbackId, answer.trim()) ?: throw FeedbackNotFoundException()
        val edited = before.answer != null
        val notified = !edited || renotify
        if (notified) notify(saved)
        afterCommit {
            log.info(
                "문의 답변 등록 완료: feedbackId={}, operatorUserId={}, userId={}, edited={}, notified={}",
                feedbackId,
                operatorUserId,
                saved.userId,
                edited,
                notified,
            )
        }
        return Result(saved, notified)
    }

    private fun notify(feedback: Feedback) {
        val feedbackId = requireNotNull(feedback.id)
        val answeredAt = requireNotNull(feedback.answeredAt)
        events.publishEvent(
            NotificationRequested(
                kind = NOTIFICATION_KIND,
                recipientUserId = feedback.userId,
                resourceId = feedbackId,
                payload = mapOf("feedbackId" to feedbackId),
                workspaceId = null,
                dedupeKey = "$NOTIFICATION_KIND:$feedbackId:$answeredAt",
            ),
        )
        outbox.save(
            OutboxEvent.of(
                eventType = FeedbackOutboxEvent.INQUIRY_ANSWERED_MAIL_REQUESTED.name,
                aggregateId = feedbackId,
                groupKey = feedbackId,
                payload = emptyMap(),
                now = clock.instant(),
            ),
        )
    }

    data class Result(val feedback: Feedback, val notified: Boolean)

    private companion object {
        val NOTIFICATION_KIND = NotificationKind.INQUIRY_ANSWERED.name
    }
}
