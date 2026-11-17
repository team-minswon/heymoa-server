package com.heymoa.feedback.application

import com.heymoa.notification.application.MailUnsubscribeHandler
import com.heymoa.notification.application.NotificationSettingsHandler
import com.heymoa.notification.domain.NotificationChannel
import com.heymoa.notification.domain.NotificationKind
import com.heymoa.shared.application.WebLinks
import com.heymoa.shared.application.email.EmailRejectedException
import com.heymoa.shared.application.email.EmailSendPort
import com.heymoa.shared.application.email.mailLanguage
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.infra.MailMetrics
import com.heymoa.shared.infra.WebProperties
import com.heymoa.user.application.UserRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class SendInquiryAnsweredMailService(
    private val feedbackRepository: FeedbackRepository,
    private val userRepository: UserRepository,
    private val settings: NotificationSettingsHandler,
    private val unsubscribe: MailUnsubscribeHandler,
    private val emailSendPort: EmailSendPort,
    private val mailMetrics: MailMetrics,
    private val web: WebProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(readOnly = true)
    operator fun invoke(feedbackId: String, eventId: Long?) {
        val feedback = feedbackRepository.findById(feedbackId)
        val answer = feedback?.answer
        if (feedback == null || feedback.answeredAt == null ||
            answer == null
        ) {
            return skip(feedbackId, eventId, "feedback_not_found")
        }
        val user = userRepository.findById(feedback.userId) ?: return skip(feedbackId, eventId, "user_not_found")
        if (user.isDeleted) return skip(feedbackId, eventId, "user_deleted")
        if (!settings.receives(
                feedback.userId,
                KIND,
                NotificationChannel.EMAIL,
            )
        ) {
            return skip(feedbackId, eventId, "muted")
        }

        val language = mailLanguage(user.language)
        val email = InquiryAnsweredEmail(
            feedbackId = feedbackId,
            to = user.email,
            feedbackKind = feedback.kind,
            receivedAt = requireNotNull(feedback.createdAt),
            question = feedback.message,
            answer = answer,
            inquiryUrl = WebLinks.fromMail(WebLinks.inquiry(web.baseUrl, feedbackId), MailKind.INQUIRY_ANSWERED),
            unsubscribe = unsubscribe.links(feedback.userId, KIND, language),
            settingsUrl = WebLinks.fromMail(WebLinks.notificationSettings(web.baseUrl), MailKind.INQUIRY_ANSWERED),
            language = language,
        )
        try {
            emailSendPort.send(email)
        } catch (e: EmailRejectedException) {
            mailMetrics.failed(MailKind.INQUIRY_ANSWERED)
            if (!e.byRecipient) throw e
            return skip(feedbackId, eventId, "recipient_invalid")
        } catch (e: Exception) {
            mailMetrics.failed(MailKind.INQUIRY_ANSWERED)
            throw e
        }
        mailMetrics.sent(MailKind.INQUIRY_ANSWERED)
        log.info(
            "문의 답변 메일 발송 완료: feedbackId={}, userId={}, eventId={}",
            feedbackId,
            feedback.userId,
            eventId,
        )
    }

    private fun skip(feedbackId: String, eventId: Long?, reason: String) {
        log.info("문의 답변 메일 발송 건너뜀: feedbackId={}, eventId={}, reason={}", feedbackId, eventId, reason)
    }

    private companion object {
        val KIND = NotificationKind.INQUIRY_ANSWERED
    }
}
