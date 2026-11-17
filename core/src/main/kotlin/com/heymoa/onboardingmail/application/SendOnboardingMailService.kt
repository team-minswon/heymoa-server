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

data class SendOnboardingMailCommand(val userId: String, val queuedAt: Instant, val eventId: Long? = null)

/** 최대 한 번 보냅니다. SES 에는 멱등 키가 없어 중복과 누락을 둘 다 막을 수 없고, 누락을 받아들입니다. */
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
