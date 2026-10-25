package com.heymoa.notification.application

import com.heymoa.notification.domain.NotificationOutboxEvent
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.RecordingInvitationEmailSender
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.OutboxEventStore
import com.heymoa.support.outbox.OutboxDrain
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

/** 광고성 정보 수신 동의(APP-1392): 바꿀 때마다 일시를 적고 확인 메일이 한 통 나가며, 같은 값 재요청은 아무것도 하지 않는가. */
class MarketingConsentFlowIT(
    private val change: ChangeMarketingConsentService,
    private val get: GetNotificationSettingsService,
    private val count: CountMarketingConsentReconfirmTargetsService,
    private val recordingSender: RecordingInvitationEmailSender,
    private val outbox: OutboxEventStore,
    private val drain: OutboxDrain,
    private val fixtures: Fixtures,
    private val jdbc: JdbcTemplate,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun reset() = recordingSender.reset()

    private fun mails() = recordingSender.sent.filterIsInstance<MarketingConsentEmail>()

    private fun requested() =
        outbox.findAll().count { it.eventType == NotificationOutboxEvent.MARKETING_CONSENT_MAIL_REQUESTED.name }

    private fun row(userId: String) = jdbc.queryForMap(
        "select agreed, agreed_at, withdrawn_at from marketing_consents where user_id = ?",
        userId,
    )

    @Test
    fun `기본은 동의하지 않음이고 거부를 다시 보내도 행·메일이 생기지 않는다`() {
        val userId = requireNotNull(fixtures.user().id)
        val before = requested()

        assertThat(get(userId).marketingEmail.agreed).isFalse()
        assertThat(get(userId).marketingEmail.changedAt).isNull()
        assertThat(change(userId, false).marketingEmail.agreed).isFalse()
        drain()

        assertThat(
            jdbc.queryForObject("select count(*) from marketing_consents where user_id = ?", Int::class.java, userId),
        )
            .isZero()
        assertThat(requested()).isEqualTo(before)
        assertThat(mails()).isEmpty()
    }

    @Test
    fun `동의·철회마다 일시를 적고 확인 메일이 한 통씩 나가며 같은 값 재요청은 메일이 없다`() {
        val user = fixtures.user()
        val userId = requireNotNull(user.id)

        val agreed = change(userId, true)
        change(userId, true)
        drain()

        assertThat(agreed.marketingEmail.agreed).isTrue()
        assertThat(agreed.marketingEmail.changedAt).isNotNull()
        assertThat(row(userId)["agreed_at"]).isNotNull()
        assertThat(row(userId)["withdrawn_at"]).isNull()
        assertThat(mails().map { it.to to it.agreed }).containsExactly(user.email to true)

        change(userId, false)
        change(userId, false)
        drain()

        assertThat(row(userId)["agreed"]).isEqualTo(false)
        assertThat(row(userId)["agreed_at"]).isNotNull()
        assertThat(row(userId)["withdrawn_at"]).isNotNull()
        assertThat(mails().map { it.agreed }).containsExactly(true, false)
    }

    @Test
    fun `동의한 지 2년에서 30일 모자라는 사람부터 재확인 대상으로 센다`() {
        val old = requireNotNull(fixtures.user().id)
        val recent = requireNotNull(fixtures.user().id)
        change(old, true)
        change(recent, true)
        val before = count()
        jdbc.update(
            "update marketing_consents set agreed_at = now() - interval '2 years' + interval '29 days' where user_id = ?",
            old,
        )
        jdbc.update(
            "update marketing_consents set agreed_at = now() - interval '2 years' + interval '31 days' where user_id = ?",
            recent,
        )

        assertThat(count()).isEqualTo(before + 1)
    }
}
