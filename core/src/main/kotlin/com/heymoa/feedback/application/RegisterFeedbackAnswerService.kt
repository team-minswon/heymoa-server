package com.heymoa.feedback.application

import com.heymoa.feedback.application.exception.FeedbackNotFoundException
import com.heymoa.feedback.domain.Feedback
import com.heymoa.feedback.domain.FeedbackOutboxEvent
import com.heymoa.notification.domain.NotificationKind
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.application.event.NotificationRequested
import com.heymoa.shared.infra.FeedbackAdminProperties
import com.heymoa.user.application.UserRepository
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 운영자가 문의에 답변을 등록한다(APP-1398). 처음 등록하면 사용자에게 알리고, 고치면 [renotify] 일 때만 다시 알린다.
 *
 * 알림은 두 갈래이고 각자 사용자 설정(「문의 답변」·인앱/메일 모두 끄기)을 따른다 — 인앱은 알림 디스패처가 같은 트랜잭션에서, 메일은
 * 아웃박스를 거쳐 큐 소비자([SendInquiryAnsweredMailService])가 보내기 직전에 판정한다. 둘 다 꺼져 있으면 「내 문의」에서만 보인다.
 *
 * 운영자가 아니면 문의가 없을 때와 같은 404 다. 로그에 답변 본문을 싣지 않는다.
 */
@Service
class RegisterFeedbackAnswerService(
    private val feedbackRepository: FeedbackRepository,
    private val userRepository: UserRepository,
    private val admins: FeedbackAdminProperties,
    private val outbox: OutboxEventRepository,
    private val events: ApplicationEventPublisher,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(operatorUserId: String, feedbackId: String, answer: String, renotify: Boolean): Result {
        val operator = userRepository.findById(operatorUserId)
        if (operator == null || !admins.allows(operator.email)) throw FeedbackNotFoundException()
        val before = feedbackRepository.findById(feedbackId) ?: throw FeedbackNotFoundException()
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
                // 재알림마다 새 행이어야 한다. 등록 시각으로 사건을 가른다(최대 58자, DB 상한 100자)
                dedupeKey = "$NOTIFICATION_KIND:$feedbackId:$answeredAt",
            ),
        )
        outbox.save(
            OutboxEvent.of(
                eventType = FeedbackOutboxEvent.INQUIRY_ANSWERED_MAIL_REQUESTED.name,
                aggregateId = feedbackId,
                groupKey = feedbackId,
                // 식별자만 싣는다. 수신자·설정·답변은 소비자가 보내기 직전에 다시 읽는다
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
