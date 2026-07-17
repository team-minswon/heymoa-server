package com.heymoa.auth.presentation.api

import com.heymoa.auth.application.SignupTicketTokenHandler
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.auth.domain.SignupTicket
import com.heymoa.auth.infra.persistence.SignupTicketJpaRepository
import com.heymoa.common.presentation.api.security.AuthProperties
import com.heymoa.support.AbstractE2eTest
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import java.time.Duration
import java.time.Instant

class AuthSignupControllerE2eTest(
    private val signupTicketJpaRepository: SignupTicketJpaRepository,
    private val tokenHandler: SignupTicketTokenHandler,
    private val authProperties: AuthProperties,
) : AbstractE2eTest() {
    @Test
    fun `가입 티켓 쿠키로 가입 정보를 조회한다`() {
        saveTicket(rawToken = "raw-signup-ticket", issuedAt = Instant.now())

        given()
            .cookie(authProperties.signupTicket.cookie.name, "raw-signup-ticket")
            .get("/v1/auth/signup/context")
            .then()
            .statusCode(200)
            .header(HttpHeaders.CACHE_CONTROL, equalTo("no-store"))
            .body("data.email", equalTo("user@example.com"))
            .body("data.name", equalTo("사용자"))
            .body("data.image", nullValue())
            .body("data.invitationId", nullValue())
    }

    @Test
    fun `가입 티켓 쿠키가 없으면 401이고 쿠키를 만료한다`() {
        val cookies = given()
            .get("/v1/auth/signup/context")
            .then()
            .statusCode(401)
            .body("error.code", equalTo("SIGNUP_TICKET_REQUIRED"))
            .extract().headers().getValues(HttpHeaders.SET_COOKIE)

        assertThat(cookies).hasSize(1)
        assertThat(cookies.single()).contains("signup_ticket=", "Max-Age=0")
    }

    @Test
    fun `만료된 가입 티켓은 410이고 쿠키를 만료한다`() {
        saveTicket(rawToken = "expired-ticket", issuedAt = Instant.now().minus(Duration.ofMinutes(11)))

        val cookies = given()
            .cookie(authProperties.signupTicket.cookie.name, "expired-ticket")
            .get("/v1/auth/signup/context")
            .then()
            .statusCode(410)
            .body("error.code", equalTo("SIGNUP_TICKET_EXPIRED"))
            .extract().headers().getValues(HttpHeaders.SET_COOKIE)

        assertThat(cookies).hasSize(1)
        assertThat(cookies.single()).contains("signup_ticket=", "Max-Age=0")
    }

    private fun saveTicket(rawToken: String, issuedAt: Instant) {
        signupTicketJpaRepository.saveAndFlush(
            SignupTicket.create(
                provider = AccountProvider.GOOGLE,
                providerAccountId = "google-$rawToken",
                email = "user@example.com",
                name = "사용자",
                image = null,
                invitationId = null,
                tokenDigest = tokenHandler.digest(rawToken),
                now = issuedAt,
                ttl = Duration.ofMinutes(10),
            ),
        )
    }
}
