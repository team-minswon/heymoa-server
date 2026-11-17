package com.heymoa.notification.application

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
import java.time.Instant

@Service
class SendMarketingConsentMailService(
    private val users: UserRepository,
    private val emailSendPort: EmailSendPort,
    private val mailMetrics: MailMetrics,
    private val web: WebProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(readOnly = true)
    operator fun invoke(userId: String, agreed: Boolean, changedAt: Instant) {
        val user = users.findById(userId)?.takeUnless { it.isDeleted } ?: return skip(userId, "user_unavailable")
        val email = MarketingConsentEmail(
            userId = userId,
            to = user.email,
            agreed = agreed,
            changedAt = changedAt,
            settingsUrl = WebLinks.fromMail(WebLinks.notificationSettings(web.baseUrl), KIND),
            language = mailLanguage(user.language),
        )
        try {
            emailSendPort.send(email)
        } catch (e: EmailRejectedException) {
            mailMetrics.failed(KIND)
            if (!e.byRecipient) throw e
            return skip(userId, "recipient_invalid")
        } catch (e: Exception) {
            mailMetrics.failed(KIND)
            throw e
        }
        mailMetrics.sent(KIND)
        log.info("광고성 정보 수신 동의 확인 메일 발송 완료: userId={}, agreed={}", userId, agreed)
    }

    private fun skip(userId: String, reason: String) {
        log.info("광고성 정보 수신 동의 확인 메일 발송 건너뜀: userId={}, reason={}", userId, reason)
    }

    private companion object {
        val KIND = MailKind.MARKETING_CONSENT_CHANGED
    }
}
