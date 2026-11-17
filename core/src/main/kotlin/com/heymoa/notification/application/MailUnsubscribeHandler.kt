package com.heymoa.notification.application

import com.heymoa.notification.application.dto.MailUnsubscribeResult
import com.heymoa.notification.application.dto.UnsubscribeLinks
import com.heymoa.notification.application.exception.InvalidUnsubscribeTokenException
import com.heymoa.notification.application.exception.InvalidUnsubscribeTokenException.Reason
import com.heymoa.notification.application.exception.MailUnsubscribeRateLimitedException
import com.heymoa.notification.domain.NotificationKind
import com.heymoa.notification.domain.NotificationSettings
import com.heymoa.shared.application.MeetingAutoEndSwitch
import com.heymoa.shared.domain.Language
import com.heymoa.shared.infra.MailUnsubscribeProperties
import com.heymoa.shared.infra.WebProperties
import com.heymoa.user.application.UserRepository
import org.springframework.stereotype.Component
import java.time.Duration

@Component
class MailUnsubscribeHandler(
    private val tokenPort: UnsubscribeTokenPort,
    private val settingsRepository: NotificationSettingsRepository,
    private val userRepository: UserRepository,
    private val rateLimit: MailUnsubscribeRateLimitPort,
    private val web: WebProperties,
    private val properties: MailUnsubscribeProperties,
    private val autoEnd: MeetingAutoEndSwitch,
) {
    fun links(userId: String, kind: NotificationKind, language: Language): UnsubscribeLinks {
        val token = tokenPort.issue(userId, kind, settingsRepository.find(userId).unsubscribeTokenVersion)
        return UnsubscribeLinks(
            pageUrl = "${web.baseUrl}/unsubscribe?t=$token&lang=${language.code}",
            oneClickUrl = "${properties.apiBaseUrl}/v1/mail/unsubscribe?t=$token",
        )
    }

    fun verify(token: String): Verified {
        val read = tokenPort.read(token)
        if (!rateLimit.tryAcquire(read.userId, RATE_LIMIT, RATE_WINDOW)) throw MailUnsubscribeRateLimitedException()
        val settings = settingsRepository.find(read.userId)
        if (settings.unsubscribeTokenVersion != read.version) throw InvalidUnsubscribeTokenException(Reason.REVOKED)
        val user = userRepository.findById(read.userId) ?: throw InvalidUnsubscribeTokenException(Reason.REVOKED)
        return Verified(read.userId, read.kind, read.kind.policy.settingOwner ?: read.kind, settings, mask(user.email))
    }

    fun result(verified: Verified, unsubscribed: Boolean) =
        MailUnsubscribeResult(verified.settingKind, verified.maskedEmail, unsubscribed, autoEnd.isActive())

    data class Verified(
        val userId: String,
        val mailKind: NotificationKind,
        val settingKind: NotificationKind,
        val settings: NotificationSettings,
        val maskedEmail: String,
    )

    companion object {
        private const val RATE_LIMIT = 20
        private val RATE_WINDOW: Duration = Duration.ofMinutes(10)

        fun mask(email: String): String {
            val at = email.lastIndexOf('@')
            if (at <= 0) return "***"
            val local = email.substring(0, at)
            return local.take(if (local.length <= 2) 1 else 2) + "***" + email.substring(at)
        }
    }
}
