package com.heymoa.notification.presentation.api

import com.heymoa.common.presentation.api.logging.UnsubscribeTokenTraceFilter
import com.heymoa.notification.application.NotificationSettingsRepository
import com.heymoa.notification.application.UnsubscribeTokenPort
import com.heymoa.notification.domain.NotificationChannel.EMAIL
import com.heymoa.notification.domain.NotificationKind.MEETING_AUTO_ENDED
import com.heymoa.notification.domain.NotificationKind.MEETING_PAUSED_REMINDER
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter
import io.opentelemetry.sdk.trace.SdkTracerProvider
import io.opentelemetry.sdk.trace.export.SimpleSpanProcessor
import io.restassured.RestAssured.given
import io.restassured.config.RedirectConfig.redirectConfig
import io.restassured.config.RestAssuredConfig
import jakarta.servlet.http.Cookie
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.ListableBeanFactory
import org.springframework.boot.web.servlet.AbstractFilterRegistrationBean
import org.springframework.boot.web.servlet.ServletContextInitializerBeans
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.oauth2.jose.jws.MacAlgorithm
import org.springframework.security.oauth2.jwt.JwsHeader
import org.springframework.security.oauth2.jwt.JwtClaimsSet
import org.springframework.security.oauth2.jwt.JwtEncoder
import org.springframework.security.oauth2.jwt.JwtEncoderParameters
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext
import java.time.Instant

/** 로그인·쿠키·CSRF 없이 토큰만으로 끝나는가. 리다이렉트를 따라가지 않게 두고 응답 그 자체를 본다. */
class MailUnsubscribeControllerApiTest(
    private val fixtures: Fixtures,
    private val tokens: UnsubscribeTokenPort,
    private val settings: NotificationSettingsRepository,
    private val jdbcTemplate: JdbcTemplate,
    private val jwtEncoder: JwtEncoder,
    private val context: WebApplicationContext,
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

    /**
     * 만료된 access 쿠키가 붙은 브라우저에서 링크를 눌러도 수신거부가 되고, 스팬의 쿼리는 토큰 대신 REDACTED 다(APP-1360).
     * 전에는 쿠키를 읽은 resource server 가 401 로 먼저 끝내, 보안 체인 뒤에 있던 [UnsubscribeTokenTraceFilter] 에 닿지 않았다.
     *
     * 스팬은 서버가 아니라 이 스레드에서 만들어야 해서 MockMvc 로 본다. 필터는 Boot 가 서블릿에 등록하는 그 순서
     * ([ServletContextInitializerBeans]) 그대로 건다 — 보안 체인과 이 필터의 실제 순서를 보는 것이 요점이다.
     */
    @Test
    fun `만료 쿠키가 붙어도 수신거부가 되고 스팬의 쿼리에는 토큰이 남지 않는다`() {
        val userId = requireNotNull(fixtures.user().id)
        val token = tokens.issue(userId, MEETING_PAUSED_REMINDER, 0)
        val expired = expiredAccessToken()

        given().config(noRedirect).cookie(cookieName(), expired)
            .contentType("application/x-www-form-urlencoded")
            .body("List-Unsubscribe=One-Click")
            .post("/v1/mail/unsubscribe?t=$token")
            .then().statusCode(200)
            .body("data.unsubscribed", equalTo(true))

        val exporter = InMemorySpanExporter.create()
        val tracer = SdkTracerProvider.builder().addSpanProcessor(
            SimpleSpanProcessor.create(exporter),
        ).build().get("test")
        val span = tracer.spanBuilder(
            "server",
        ).startSpan().setAttribute(UnsubscribeTokenTraceFilter.URL_QUERY, "t=$token")
        val status = span.makeCurrent().use {
            servletFilteredMockMvc().perform(
                get("/v1/mail/unsubscribe").queryParam("t", token).cookie(Cookie(cookieName(), expired)),
            ).andReturn().response.status
        }
        span.end()

        assertThat(status).isEqualTo(200)
        assertThat(exporter.finishedSpanItems.single().attributes.get(UnsubscribeTokenTraceFilter.URL_QUERY))
            .isEqualTo(UnsubscribeTokenTraceFilter.REDACTED)
    }

    private fun expiredAccessToken(): String {
        val now = Instant.now()
        return jwtEncoder.encode(
            JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(),
                JwtClaimsSet.builder()
                    .subject("expired-user").issuedAt(now.minusSeconds(3600)).expiresAt(now.minusSeconds(600)).build(),
            ),
        ).tokenValue
    }

    private fun servletFilteredMockMvc(): MockMvc {
        val builder = MockMvcBuilders.webAppContextSetup(context)
        ServletContextInitializerBeans(context.autowireCapableBeanFactory as ListableBeanFactory)
            .filterIsInstance<AbstractFilterRegistrationBean<*>>()
            .filter { it.isEnabled }
            .forEach {
                builder.addFilter<DefaultMockMvcBuilder>(requireNotNull(it.filter), *it.urlPatterns.toTypedArray())
            }
        return builder.build()
    }
}
