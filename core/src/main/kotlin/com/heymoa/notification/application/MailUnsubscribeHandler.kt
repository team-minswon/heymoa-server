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

/**
 * 수신거부 링크를 만들고(선택 메일 발송 쪽) 받는다(GET·POST 공통 확인). 토큰은 상태를 저장하지 않는 서명 토큰이고(APP-1311),
 * 사용자별 무효화 번호가 지금 값과 같아야 산다.
 */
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
    /**
     * 선택 메일 한 통의 링크. 메일을 보내는 소비자가 발송 직전에 부른다. 확인 화면 주소에는 메일의 [language] 를 실어 web 이 같은
     * 언어로 그린다(APP-1509). 원클릭 주소는 화면이 없어 싣지 않는다.
     */
    fun links(userId: String, kind: NotificationKind, language: Language): UnsubscribeLinks {
        val token = tokenPort.issue(userId, kind, settingsRepository.find(userId).unsubscribeTokenVersion)
        return UnsubscribeLinks(
            pageUrl = "${web.baseUrl}/unsubscribe?t=$token&lang=${language.code}",
            oneClickUrl = "${properties.apiBaseUrl}/v1/mail/unsubscribe?t=$token",
        )
    }

    /** 서명·무효화 번호·사용자를 확인하고, 사용자마다 횟수를 센다. 이메일은 가려서만 돌려준다. */
    fun verify(token: String): Verified {
        val read = tokenPort.read(token)
        if (!rateLimit.tryAcquire(read.userId, RATE_LIMIT, RATE_WINDOW)) throw MailUnsubscribeRateLimitedException()
        val settings = settingsRepository.find(read.userId)
        if (settings.unsubscribeTokenVersion != read.version) throw InvalidUnsubscribeTokenException(Reason.REVOKED)
        val user = userRepository.findById(read.userId) ?: throw InvalidUnsubscribeTokenException(Reason.REVOKED)
        return Verified(read.userId, read.kind, read.kind.policy.settingOwner ?: read.kind, settings, mask(user.email))
    }

    /** 확인·완료 화면이 같은 모양을 받는다. [MailUnsubscribeResult.autoEndActive] 는 조회 시점의 운영 플래그다. */
    fun result(verified: Verified, unsubscribed: Boolean) =
        MailUnsubscribeResult(verified.settingKind, verified.maskedEmail, unsubscribed, autoEnd.isActive())

    /** [mailKind] 는 링크가 실린 메일, [settingKind] 는 꺼지는 설정 항목이다(리마인더와 자동 종료 안내는 한 항목). */
    data class Verified(
        val userId: String,
        val mailKind: NotificationKind,
        val settingKind: NotificationKind,
        val settings: NotificationSettings,
        val maskedEmail: String,
    )

    companion object {
        // ponytail: 근거 없는 제안값. 정상 사용은 한두 번이고, 넘는 것은 자동화된 반복뿐이다
        private const val RATE_LIMIT = 20
        private val RATE_WINDOW: Duration = Duration.ofMinutes(10)

        /** 로컬 부분의 앞 두 글자(한두 글자면 한 글자)만 남긴다. 도메인은 그대로 둔다 — 어느 계정인지 알아볼 만큼만. */
        fun mask(email: String): String {
            val at = email.lastIndexOf('@')
            if (at <= 0) return "***"
            val local = email.substring(0, at)
            return local.take(if (local.length <= 2) 1 else 2) + "***" + email.substring(at)
        }
    }
}
