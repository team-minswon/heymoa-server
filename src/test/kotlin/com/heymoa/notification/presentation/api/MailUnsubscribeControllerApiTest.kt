package com.heymoa.notification.presentation.api

import com.heymoa.notification.application.NotificationSettingsRepository
import com.heymoa.notification.application.UnsubscribeTokenPort
import com.heymoa.notification.domain.NotificationChannel.EMAIL
import com.heymoa.notification.domain.NotificationKind.MEETING_AUTO_ENDED
import com.heymoa.notification.domain.NotificationKind.MEETING_PAUSED_REMINDER
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import io.restassured.RestAssured.given
import io.restassured.config.RedirectConfig.redirectConfig
import io.restassured.config.RestAssuredConfig
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

/** 로그인·쿠키·CSRF 없이 토큰만으로 끝나는가. 리다이렉트를 따라가지 않게 두고 응답 그 자체를 본다. */
class MailUnsubscribeControllerApiTest(
    private val fixtures: Fixtures,
    private val tokens: UnsubscribeTokenPort,
    private val settings: NotificationSettingsRepository,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractApiTest() {
    private val noRedirect = RestAssuredConfig.config().redirect(redirectConfig().followRedirects(false))

    private fun reminderMail(userId: String) = settings.find(userId).choice(MEETING_PAUSED_REMINDER, EMAIL)

    @Test
    fun `링크를 열어도 꺼지지 않고, 원클릭 POST 가 쿠키 없이 끄며 여러 번 보내도 같다`() {
        val userId = requireNotNull(fixtures.user(email = "alice@example.com").id)
        val token = tokens.issue(userId, MEETING_AUTO_ENDED, 0)

        given().config(noRedirect).queryParam("t", token)
            .get("/v1/mail/unsubscribe")
            .then().statusCode(200)
            .body("data.kind", equalTo("MEETING_PAUSED_REMINDER"))
            .body("data.email", equalTo("al***@example.com"))
            .body("data.unsubscribed", equalTo(false))
        assertThat(reminderMail(userId)).isTrue()

        repeat(2) {
            given().config(noRedirect)
                .contentType("application/x-www-form-urlencoded")
                .body("List-Unsubscribe=One-Click")
                .post("/v1/mail/unsubscribe?t=$token")
                .then().statusCode(200)
                .header("Location", equalTo(null))
                .body("data.unsubscribed", equalTo(true))
        }
        assertThat(reminderMail(userId)).isFalse()
        assertThat(settings.find(userId).receives(MEETING_AUTO_ENDED, EMAIL)).isFalse()
    }

    @Test
    fun `무효화 번호가 올라간 사용자의 이전 링크는 유효하지 않은 링크다`() {
        val userId = requireNotNull(fixtures.user().id)
        val token = tokens.issue(userId, MEETING_PAUSED_REMINDER, 0)
        jdbcTemplate.update(
            "insert into notification_settings (user_id, unsubscribe_token_version) values (?, 1)",
            userId,
        )

        given().config(noRedirect).post("/v1/mail/unsubscribe?t=$token")
            .then().statusCode(400)
            .body("error.code", equalTo("UNSUBSCRIBE_LINK_INVALID"))
        assertThat(reminderMail(userId)).isTrue()
    }
}
