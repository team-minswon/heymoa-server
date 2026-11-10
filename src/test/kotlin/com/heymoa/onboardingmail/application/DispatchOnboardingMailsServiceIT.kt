package com.heymoa.onboardingmail.application

import com.heymoa.notification.application.NotificationSettingsRepository
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.email.EmailRejectedException
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.SERVICE_ZONE
import com.heymoa.shared.infra.MailMetrics
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.RecordingInvitationEmailSender
import com.heymoa.support.fixture.Fixtures
import com.heymoa.user.application.UserRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * 첫 가입 안내 메일(PRO-73): 예약 시각, 발송 창, 아웃박스 접수, 소비자의 재확인과 최대 한 번 발송. 시계를 바꿔 끼우려고 서비스는 직접 만든다.
 * 아웃박스는 기록만 하는 가짜다 — 실제 저장소는 커밋 직후 발행을 걸어 검사 밖의 소비자 빈이 같은 행을 건드린다.
 */
class DispatchOnboardingMailsServiceIT(
    private val fixtures: Fixtures,
    private val users: UserRepository,
    private val settings: NotificationSettingsRepository,
    private val schedules: OnboardingMailScheduleRepository,
    private val mailMetrics: MailMetrics,
    private val sender: RecordingInvitationEmailSender,
    private val transactionTemplate: TransactionTemplate,
    private val jdbc: JdbcTemplate,
) : AbstractIntegrationTest() {
    private val since = kst("2026-11-09T00:00").minusSeconds(1)
    private val enabled = OnboardingMailProperties(enabled = true, since = since)
    private val queued = mutableListOf<OutboxEvent>()

    @BeforeEach
    fun clear() {
        sender.reset()
        queued.clear()
    }

    private fun kst(text: String): Instant = LocalDateTime.parse(text).atZone(SERVICE_ZONE).toInstant()

    private fun clock(at: String) = Clock.fixed(kst(at), ZoneOffset.UTC)

    private fun tick(at: String, props: OnboardingMailProperties = enabled) =
        DispatchOnboardingMailsService(schedules, RecordingOutbox(queued), props, transactionTemplate, clock(at))()

    private fun consumer(at: String) = SendOnboardingMailService(
        schedules,
        users,
        settings,
        sender,
        mailMetrics,
        enabled,
        transactionTemplate,
        clock(at),
    )

    /** 접수된 봉투를 [at] 에 소비한다. 같은 봉투를 다시 넘기면 재배달이다. */
    private fun deliver(at: String, event: OutboxEvent) = consumer(at)(
        SendOnboardingMailCommand(
            event.aggregateId,
            Instant.parse(event.payload[DispatchOnboardingMailsService.QUEUED_AT] as String),
        ),
    )

    private fun deliverAll(at: String) = queued.toList().forEach { deliver(at, it) }

    private fun signedUp(at: String, language: Language? = null): String {
        val id = requireNotNull(fixtures.user().id)
        jdbc.update("update users set created_at = ? where id = ?", Timestamp.from(kst(at)), id)
        if (language != null) setLanguage(id, language)
        return id
    }

    private fun setLanguage(id: String, language: Language) {
        jdbc.update("update users set language = ? where id = ?", language.code, id)
    }

    private fun row(id: String) = jdbc.queryForMap(
        "select status, send_at, sent_at, skipped_reason from onboarding_mail_schedules where user_id = ?",
        id,
    )

    private fun eventsOf(id: String) = queued.filter { it.aggregateId == id }

    private fun sentTo(id: String) = sender.sent.filter { it.referenceId == id }

    @Test
    fun `가입 후 6시간 이상 지난 다음 평일 08시 30분에 접수되고 한 번만 나간다`() {
        val id = signedUp("2026-11-09T14:00") // 월 14:00 → 화 08:30

        tick("2026-11-09T14:05")
        assertThat(row(id)["status"]).isEqualTo("PENDING")
        assertThat((row(id)["send_at"] as Timestamp).toInstant()).isEqualTo(kst("2026-11-10T08:30"))

        tick("2026-11-10T08:29")
        assertThat(eventsOf(id)).isEmpty()

        tick("2026-11-10T08:30")
        assertThat(eventsOf(id)).hasSize(1)
        assertThat(row(id)["status"]).isEqualTo("QUEUED")

        deliverAll("2026-11-10T08:30")
        assertThat(sentTo(id)).hasSize(1)
        assertThat(row(id)["status"]).isEqualTo("SENT")

        // 재배달과 다음 틱이 와도 다시 접수·발송하지 않는다
        deliverAll("2026-11-10T08:31")
        tick("2026-11-10T08:31")
        tick("2026-11-11T08:30")
        assertThat(eventsOf(id)).hasSize(1)
        assertThat(sentTo(id)).hasSize(1)
    }

    @Test
    fun `새벽에 가입하면 그날 08시 30분에 나간다`() {
        val id = signedUp("2026-11-09T02:00")

        tick("2026-11-09T08:30")
        deliverAll("2026-11-09T08:30")

        assertThat(sentTo(id)).hasSize(1)
    }

    @Test
    fun `발송 창 밖에 켜면 지난 예약도 다음 평일 아침까지 기다린다`() {
        val id = signedUp("2026-11-13T02:00") // 금 08:30 예약

        tick("2026-11-13T09:00", enabled.copy(enabled = false))
        tick("2026-11-13T14:00") // 금 오후에 켬
        tick("2026-11-14T09:00") // 토요일
        assertThat(eventsOf(id)).isEmpty()

        tick("2026-11-16T08:30") // 월
        deliverAll("2026-11-16T08:30")
        assertThat(sentTo(id)).hasSize(1)
    }

    @Test
    fun `큐에서 늦게 받아 발송 창 밖이면 접수를 거두고 다음 아침에 보낸다`() {
        val id = signedUp("2026-11-09T02:00")
        tick("2026-11-09T08:30")

        deliverAll("2026-11-09T12:00")
        assertThat(sentTo(id)).isEmpty()
        assertThat(row(id)["status"]).isEqualTo("PENDING")

        tick("2026-11-10T08:30")
        deliver("2026-11-10T08:30", eventsOf(id).last())
        assertThat(sentTo(id)).hasSize(1)
    }

    @Test
    fun `기능이 꺼져 있으면 예약만 만들고 접수하지 않는다`() {
        val id = signedUp("2026-11-09T02:00")

        tick("2026-11-09T09:00", enabled.copy(enabled = false))

        assertThat(row(id)["status"]).isEqualTo("PENDING")
        assertThat(eventsOf(id)).isEmpty()
    }

    @Test
    fun `기준 시각 이전에 가입한 사람은 예약이 생기지 않는다`() {
        val id = signedUp("2026-11-08T12:00")

        tick("2026-11-10T09:00")

        assertThat(jdbc.queryForList("select 1 from onboarding_mail_schedules where user_id = ?", id)).isEmpty()
    }

    @Test
    fun `보내는 순간의 언어로 보낸다 - 예약 뒤에 영어로 바꾸면 영어, 값이 없으면 한국어`() {
        val changed = signedUp("2026-11-09T02:00")
        val none = signedUp("2026-11-09T02:00")
        tick("2026-11-09T08:30")
        setLanguage(changed, Language.EN)

        deliverAll("2026-11-09T08:30")

        assertThat((sentTo(changed).single() as FirstMeetingGuideEmail).language).isEqualTo(Language.EN)
        assertThat((sentTo(none).single() as FirstMeetingGuideEmail).language).isEqualTo(Language.KO)
    }

    @Test
    fun `접수 뒤에 메일 알림을 끄거나 탈퇴하면 보내지 않고 사유를 남긴다`() {
        val muted = signedUp("2026-11-09T02:00")
        val deleted = signedUp("2026-11-09T02:00")
        tick("2026-11-09T08:30")
        settings.saveMutes(muted, muteAll = false, muteEmail = true)
        jdbc.update("update users set deleted_at = ? where id = ?", Timestamp.from(kst("2026-11-09T08:30")), deleted)

        deliverAll("2026-11-09T08:30")

        assertThat(sentTo(muted)).isEmpty()
        assertThat(row(muted)["skipped_reason"]).isEqualTo("mail_muted")
        assertThat(row(deleted)["skipped_reason"]).isEqualTo("user_deleted")
    }

    @Test
    fun `운영자가 취소한 행은 접수하지 않는다`() {
        val id = signedUp("2026-11-09T02:00")
        tick("2026-11-09T07:00")
        jdbc.update(
            "update onboarding_mail_schedules set status = 'CANCELLED', skipped_reason = 'operator' where user_id = ?",
            id,
        )

        tick("2026-11-09T08:30")

        assertThat(eventsOf(id)).isEmpty()
        assertThat(row(id)["status"]).isEqualTo("CANCELLED")
    }

    @Test
    fun `결과를 모르는 실패는 다시 보내지 않는다 - 최대 한 번`() {
        val id = signedUp("2026-11-09T02:00")
        tick("2026-11-09T08:30")
        sender.failNextSend(IllegalStateException("timeout"))

        deliverAll("2026-11-09T08:30")
        deliverAll("2026-11-09T08:32") // 재배달
        tick("2026-11-09T08:33")

        assertThat(sentTo(id)).isEmpty()
        assertThat(row(id)["status"]).isEqualTo("FAILED")
        assertThat(row(id)["skipped_reason"]).isEqualTo("send_failed")
        assertThat(eventsOf(id)).hasSize(1)
    }

    @Test
    fun `보내는 중에 죽어 SENDING 에 남으면 재배달해도 보내지 않고 기한 뒤 마감한다`() {
        val id = signedUp("2026-11-09T02:00")
        tick("2026-11-09T08:30")
        jdbc.update(
            "update onboarding_mail_schedules set status = 'SENDING', attempted_at = ? where user_id = ?",
            Timestamp.from(kst("2026-11-09T08:30")),
            id,
        )

        deliverAll("2026-11-09T08:31")
        assertThat(sentTo(id)).isEmpty()

        tick("2026-11-09T08:50")
        assertThat(row(id)["status"]).isEqualTo("FAILED")
        assertThat(row(id)["skipped_reason"]).isEqualTo("send_unknown")
    }

    @Test
    fun `접수 뒤 메시지가 사라지면 기한 뒤 마감하고 다시 접수하지 않는다`() {
        val id = signedUp("2026-11-09T02:00")
        tick("2026-11-09T08:30")

        tick("2026-11-09T08:50")

        assertThat(row(id)["status"]).isEqualTo("FAILED")
        assertThat(row(id)["skipped_reason"]).isEqualTo("delivery_failed")
        assertThat(eventsOf(id)).hasSize(1)
    }

    @Test
    fun `받는 주소 탓으로 거절되면 건너뜀으로 끝낸다`() {
        val id = signedUp("2026-11-09T02:00")
        tick("2026-11-09T08:30")
        sender.failNextSend(EmailRejectedException("BadRequest", byRecipient = true))

        deliverAll("2026-11-09T08:30")

        assertThat(row(id)["status"]).isEqualTo("SKIPPED")
        assertThat(row(id)["skipped_reason"]).isEqualTo("recipient_invalid")
    }

    /** 저장만 기록하고 일련 번호를 붙여 돌려준다. */
    private class RecordingOutbox(private val saved: MutableList<OutboxEvent>) : OutboxEventRepository {
        override fun save(event: OutboxEvent): OutboxEvent {
            saved += event
            return OutboxEvent.restore(
                9_000L + saved.size,
                event.eventType,
                event.groupKey,
                event.aggregateId,
                event.payload,
                event.status,
                event.retryCount,
                event.lastError,
                event.nextAttemptAt,
                event.publishedAt,
                Instant.EPOCH,
                Instant.EPOCH,
            )
        }

        override fun claimPending(now: Instant, limit: Int) = emptyList<OutboxEvent>()

        override fun claimPendingById(id: Long, now: Instant): OutboxEvent? = null

        override fun findOldestOverdueSince(now: Instant): Instant? = null

        override fun countFailedByEventType() = emptyMap<String, Long>()
    }
}
