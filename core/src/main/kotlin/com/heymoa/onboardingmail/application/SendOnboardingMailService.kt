package com.heymoa.onboardingmail.application

import com.heymoa.notification.application.NotificationSettingsRepository
import com.heymoa.onboardingmail.application.OnboardingMailScheduleRepository.Status
import com.heymoa.onboardingmail.domain.OnboardingMailTiming
import com.heymoa.shared.application.email.EmailRejectedException
import com.heymoa.shared.application.email.EmailSendPort
import com.heymoa.shared.application.email.mailLanguage
import com.heymoa.shared.domain.MailKind
import com.heymoa.shared.infra.MailMetrics
import com.heymoa.user.application.UserRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant

/** 큐에서 받은 첫 가입 안내 메일 한 통. [queuedAt] 은 접수 표식이다 — 행의 표식과 다르면 이미 처리된 중복 배달이다. */
data class SendOnboardingMailCommand(val userId: String, val queuedAt: Instant, val eventId: Long? = null)

/**
 * 첫 가입 안내 메일 한 통을 **최대 한 번** 보낸다(PRO-73). SES 에는 멱등 키가 없어 중복과 누락을 둘 다 막을 수 없다 — 안내 메일은 두 번
 * 가는 쪽이 더 나쁘므로 누락을 받아들인다.
 *
 * 1. 트랜잭션 하나에서 행을 잠그고 재확인한다. `QUEUED` 이고 이 메시지의 표식이 아니면 버린다(중복 배달·이미 시도함). 발송 창 밖이면
 *    접수를 거두고(`PENDING`) 다음 평일 아침을 기다린다. 탈퇴·메일 끔이면 `SKIPPED`. 통과하면 `SENDING` 을 **커밋하고 나서** 보낸다.
 * 2. SES 호출은 트랜잭션 밖이다 — 응답을 기다리는 동안 DB 연결·잠금을 쥐지 않는다.
 * 3. 보냈으면 `SENT`. 받는 주소 탓 거절은 `SKIPPED`(`recipient_invalid`). 그 밖의 실패는 SES 가 받았는지 모르므로 `FAILED`
 *    (`send_failed`)로 마감하고 던지지 않는다 — 재배달해도 `SENDING` 을 만나 보내지 않는다. 운영자가 확인 뒤 `PENDING` 으로 되돌릴 수 있다.
 */
@Service
class SendOnboardingMailService(
    private val schedules: OnboardingMailScheduleRepository,
    private val users: UserRepository,
    private val settings: NotificationSettingsRepository,
    private val emailSendPort: EmailSendPort,
    private val mailMetrics: MailMetrics,
    private val properties: OnboardingMailProperties,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    operator fun invoke(command: SendOnboardingMailCommand) {
        val email = transactionTemplate.execute { claim(command) } ?: return
        try {
            emailSendPort.send(email)
        } catch (e: EmailRejectedException) {
            mailMetrics.failed(MailKind.FIRST_MEETING_GUIDE)
            val reason = if (e.byRecipient) "recipient_invalid" else "request_rejected"
            val status = if (e.byRecipient) Status.SKIPPED else Status.FAILED
            return finish(command, status, reason)
        } catch (e: Exception) {
            mailMetrics.failed(MailKind.FIRST_MEETING_GUIDE)
            log.warn(
                "첫 가입 안내 메일 결과 모름: userId={}, eventId={}, exception={}",
                command.userId,
                command.eventId,
                e.javaClass.simpleName,
            )
            return finish(command, Status.FAILED, "send_failed")
        }
        transactionTemplate.executeWithoutResult { schedules.markSent(command.userId, clock.instant()) }
        mailMetrics.sent(MailKind.FIRST_MEETING_GUIDE)
        log.info("첫 가입 안내 메일 발송 완료: userId={}, eventId={}", command.userId, command.eventId)
    }

    private fun claim(command: SendOnboardingMailCommand): FirstMeetingGuideEmail? {
        val userId = command.userId
        val row = schedules.lock(userId)
        if (row == null || row.status != Status.QUEUED || row.queuedAt != command.queuedAt) {
            return drop(command, "duplicate")
        }
        val now = clock.instant()
        if (!OnboardingMailTiming.inWindow(now, properties.sendTime, properties.sendWindow)) {
            schedules.requeue(userId)
            return drop(command, "outside_window")
        }
        val user = users.findById(userId) ?: return skip(command, "user_not_found")
        if (user.isDeleted) return skip(command, "user_deleted")
        if (settings.find(userId).muteEmail) return skip(command, "mail_muted")
        schedules.markSending(userId, now)
        return FirstMeetingGuideEmail(userId, user.email, mailLanguage(user.language))
    }

    private fun skip(command: SendOnboardingMailCommand, reason: String): FirstMeetingGuideEmail? {
        schedules.close(command.userId, Status.SKIPPED, reason)
        return drop(command, reason)
    }

    private fun drop(command: SendOnboardingMailCommand, reason: String): FirstMeetingGuideEmail? {
        log.info("첫 가입 안내 메일 건너뜀: userId={}, eventId={}, reason={}", command.userId, command.eventId, reason)
        return null
    }

    private fun finish(command: SendOnboardingMailCommand, status: Status, reason: String) {
        transactionTemplate.executeWithoutResult { schedules.close(command.userId, status, reason) }
        log.info("첫 가입 안내 메일 마감: userId={}, eventId={}, reason={}", command.userId, command.eventId, reason)
    }
}
