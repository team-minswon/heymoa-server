package com.heymoa.onboardingmail.application

import com.heymoa.notification.application.NotificationSettingsRepository
import com.heymoa.shared.application.email.EmailRejectedException
import com.heymoa.shared.application.email.EmailSendPort
import com.heymoa.shared.application.email.mailLanguage
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.infra.MailMetrics
import com.heymoa.user.application.UserRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 예약 한 건을 보내기 직전에 다시 확인하고 보낸다(PRO-73). 트랜잭션 하나가 행 하나다 — 앞 사용자의 발송 기록이 뒤 사용자의 실패로
 * 사라지지 않는다. 행을 잠그므로 서버가 여러 대여도 같은 행을 두 번 처리하지 않는다.
 *
 * 탈퇴했거나 메일 알림을 끈 사용자는 보내지 않고 사유를 남긴다. 언어는 이 순간의 `users.language` 이고 없으면 한국어다.
 * 표식은 **보낸 뒤에 찍는다.** SES 가 받은 뒤 커밋 전에 죽으면 드물게 두 통이 나갈 수 있고 그것을 허용한다(먼저 찍으면 누락된다).
 * 받는 주소 탓 거절은 건너뜀으로 마감하고, 그 밖의 실패는 던져 롤백한다 — 행은 `PENDING` 으로 남아 다음 틱에 다시 시도한다.
 */
@Component
class SendOnboardingMailHandler(
    private val schedules: OnboardingMailScheduleRepository,
    private val users: UserRepository,
    private val settings: NotificationSettingsRepository,
    private val emailSendPort: EmailSendPort,
    private val mailMetrics: MailMetrics,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String) {
        if (!schedules.lockPending(userId)) return
        val user = users.findById(userId) ?: return skip(userId, "user_not_found")
        if (user.isDeleted) return skip(userId, "user_deleted")
        if (settings.find(userId).muteEmail) return skip(userId, "mail_muted")
        try {
            emailSendPort.send(FirstMeetingGuideEmail(userId, user.email, mailLanguage(user.language)))
        } catch (e: EmailRejectedException) {
            mailMetrics.failed(MailKind.FIRST_MEETING_GUIDE)
            if (!e.byRecipient) throw e
            return skip(userId, "recipient_invalid")
        } catch (e: Exception) {
            mailMetrics.failed(MailKind.FIRST_MEETING_GUIDE)
            throw e
        }
        schedules.markSent(userId, clock.instant())
        mailMetrics.sent(MailKind.FIRST_MEETING_GUIDE)
        log.info("첫 가입 안내 메일 발송 완료: userId={}", userId)
    }

    private fun skip(userId: String, reason: String) {
        schedules.markSkipped(userId, reason)
        log.info("첫 가입 안내 메일 발송 건너뜀: userId={}, reason={}", userId, reason)
    }
}
