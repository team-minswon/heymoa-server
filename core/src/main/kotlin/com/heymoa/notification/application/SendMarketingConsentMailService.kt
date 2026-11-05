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

/**
 * 큐에서 받은 확인 메일 한 통을 보낸다(APP-1392). 봉투의 동의 여부·일시는 그 변경의 사실이라 그대로 싣고, 수신자만 보내기 직전에 다시
 * 읽는다. 필수 안내라 알림 설정(메일 모두 끄기)과 관계없이 보낸다. 탈퇴한 사람에게는 보내지 않는다(주소가 자리표시다).
 * 받는 주소 탓 거절은 건너뜀으로 끝내고, 그 밖의 실패는 던져 큐가 재배달하게 한다.
 */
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
