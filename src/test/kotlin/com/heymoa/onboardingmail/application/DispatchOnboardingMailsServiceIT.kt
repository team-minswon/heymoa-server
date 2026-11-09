package com.heymoa.onboardingmail.application

import com.heymoa.notification.application.NotificationSettingsRepository
import com.heymoa.shared.application.email.EmailRejectedException
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.SERVICE_ZONE
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.RecordingInvitationEmailSender
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/** 첫 가입 안내 메일(PRO-73): 예약 시각, 한 번만 발송, 보내는 순간의 재확인. 시계와 설정을 바꿔 끼우려고 틱 서비스는 직접 만든다. */
class DispatchOnboardingMailsServiceIT(
    private val fixtures: Fixtures,
    private val settings: NotificationSettingsRepository,
    private val schedules: OnboardingMailScheduleRepository,
    private val send: SendOnboardingMailHandler,
    private val sender: RecordingInvitationEmailSender,
    private val jdbc: JdbcTemplate,
) : AbstractIntegrationTest() {
    private val since = kst("2026-11-09T00:00").minusSeconds(1)
    private val enabled = OnboardingMailProperties(enabled = true, since = since)

    @BeforeEach
    fun clear() = sender.reset()

    private fun kst(text: String): Instant = LocalDateTime.parse(text).atZone(SERVICE_ZONE).toInstant()

    private fun tick(at: String, props: OnboardingMailProperties = enabled) =
        DispatchOnboardingMailsService(schedules, send, props, Clock.fixed(kst(at), ZoneOffset.UTC))()

    private fun signedUp(at: String, language: Language? = null): String {
        val id = requireNotNull(fixtures.user().id)
        jdbc.update("update users set created_at = ? where id = ?", Timestamp.from(kst(at)), id)
        if (language != null) jdbc.update("update users set language = ? where id = ?", language.code, id)
        return id
    }

    private fun row(id: String) = jdbc.queryForMap(
        "select status, send_at, sent_at, skipped_reason from onboarding_mail_schedules where user_id = ?",
        id,
    )

    private fun sentTo(id: String) = sender.sent.filter { it.referenceId == id }

    @Test
    fun `가입 후 6시간 이상 지난 다음 평일 08시 30분에 한 번만 나간다`() {
        val id = signedUp("2026-11-09T14:00") // 월 14:00 → 화 08:30

        tick("2026-11-09T14:05")
        assertThat(row(id)["status"]).isEqualTo("PENDING")
        assertThat((row(id)["send_at"] as Timestamp).toInstant()).isEqualTo(kst("2026-11-10T08:30"))

        tick("2026-11-10T08:29")
        assertThat(sentTo(id)).isEmpty()

        tick("2026-11-10T08:30")
        assertThat(sentTo(id)).hasSize(1)
        assertThat(row(id)["status"]).isEqualTo("SENT")
        assertThat(row(id)["sent_at"]).isNotNull

        tick("2026-11-10T08:31")
        tick("2026-11-11T08:30")
        assertThat(sentTo(id)).hasSize(1)
    }

    @Test
    fun `새벽에 가입하면 그날 08시 30분에 나간다`() {
        val id = signedUp("2026-11-09T02:00")

        tick("2026-11-09T08:30")

        assertThat(sentTo(id)).hasSize(1)
    }

    @Test
    fun `기능이 꺼져 있으면 예약만 만들고 보내지 않는다`() {
        val id = signedUp("2026-11-09T02:00")

        tick("2026-11-09T09:00", enabled.copy(enabled = false))

        assertThat(row(id)["status"]).isEqualTo("PENDING")
        assertThat(sentTo(id)).isEmpty()

        tick("2026-11-09T09:01")
        assertThat(sentTo(id)).hasSize(1)
    }

    @Test
    fun `기준 시각 이전에 가입한 사람은 예약이 생기지 않는다`() {
        val id = signedUp("2026-11-08T12:00")

        tick("2026-11-10T09:00")

        assertThat(jdbc.queryForList("select 1 from onboarding_mail_schedules where user_id = ?", id)).isEmpty()
        assertThat(sentTo(id)).isEmpty()
    }

    @Test
    fun `보내는 순간의 언어로 보내고 값이 없으면 한국어다`() {
        val en = signedUp("2026-11-09T02:00", Language.EN)
        val none = signedUp("2026-11-09T02:00")

        tick("2026-11-09T08:30")

        assertThat((sentTo(en).single() as FirstMeetingGuideEmail).language).isEqualTo(Language.EN)
        assertThat((sentTo(none).single() as FirstMeetingGuideEmail).language).isEqualTo(Language.KO)
    }

    @Test
    fun `메일 알림을 껐으면 보내지 않고 사유를 남긴다`() {
        val id = signedUp("2026-11-09T02:00")
        settings.saveMutes(id, muteAll = false, muteEmail = true)

        tick("2026-11-09T08:30")

        assertThat(sentTo(id)).isEmpty()
        assertThat(row(id)["status"]).isEqualTo("SKIPPED")
        assertThat(row(id)["skipped_reason"]).isEqualTo("mail_muted")
    }

    @Test
    fun `탈퇴한 사람에게는 보내지 않는다`() {
        val id = signedUp("2026-11-09T02:00")
        jdbc.update("update users set deleted_at = ? where id = ?", Timestamp.from(kst("2026-11-09T07:00")), id)

        tick("2026-11-09T08:30")

        assertThat(sentTo(id)).isEmpty()
        assertThat(row(id)["skipped_reason"]).isEqualTo("user_deleted")
    }

    @Test
    fun `운영자가 취소한 행은 보내지 않는다`() {
        val id = signedUp("2026-11-09T02:00")
        tick("2026-11-09T07:00")
        jdbc.update(
            "update onboarding_mail_schedules set status = 'CANCELLED', skipped_reason = 'operator' where user_id = ?",
            id,
        )

        tick("2026-11-09T08:30")

        assertThat(sentTo(id)).isEmpty()
        assertThat(row(id)["status"]).isEqualTo("CANCELLED")
    }

    @Test
    fun `발송에 실패하면 대기로 남아 다음 틱에 다시 보내고 한 통만 나간다`() {
        val id = signedUp("2026-11-09T02:00")
        tick("2026-11-09T07:00")
        sender.failNextSend(IllegalStateException("throttled"))

        tick("2026-11-09T08:30")
        assertThat(row(id)["status"]).isEqualTo("PENDING")
        assertThat(sentTo(id)).isEmpty()

        tick("2026-11-09T08:31")
        assertThat(sentTo(id)).hasSize(1)
        assertThat(row(id)["status"]).isEqualTo("SENT")
    }

    @Test
    fun `받는 주소 탓으로 거절되면 건너뜀으로 끝내고 다시 보내지 않는다`() {
        val id = signedUp("2026-11-09T02:00")
        tick("2026-11-09T07:00")
        sender.failNextSend(EmailRejectedException("BadRequest", byRecipient = true))

        tick("2026-11-09T08:30")
        tick("2026-11-09T08:31")

        assertThat(row(id)["status"]).isEqualTo("SKIPPED")
        assertThat(row(id)["skipped_reason"]).isEqualTo("recipient_invalid")
        assertThat(sentTo(id)).isEmpty()
    }
}
