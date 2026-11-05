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

/**
 * 큐에서 받은 문의 답변 안내 메일 한 통을 보낸다(APP-1398). 봉투에는 문의 id 만 있고 문의(문의·답변 본문 포함)·수신자·설정은 **보내기 직전에**
 * 다시 읽는다 — 그 사이 메일을 끈 사용자에게 보내지 않고, 고친 답이면 고친 답을 싣는다. 문의·답변 본문은 로그에 남기지 않는다(APP-1404·1410).
 *
 * 발송 표식을 따로 두지 않는다. Standard 큐의 드문 중복 배달은 같은 안내가 두 통 가는 것으로 끝나고 그것을 허용한다(운영자가 손으로
 * 등록하는 양이다). 받는 주소 탓 거절은 건너뜀으로 끝내고, 그 밖의 실패는 던져 큐가 재배달하게 한다.
 */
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
        // 탈퇴한 사람의 문의는 1년 남지만 주소는 자리표시다. 보내지 않는다(PRO-69, APP-1377)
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
            // 거절 줄(errorCode)은 SesEmailSender 가 referenceId(=feedbackId)로 한 번 남긴다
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
