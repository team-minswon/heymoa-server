package com.heymoa.auth.presentation.api

import com.heymoa.auth.application.SignupTicketTokenHandler
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.auth.domain.SignupTicket
import com.heymoa.auth.infra.persistence.AccountJpaRepository
import com.heymoa.auth.infra.persistence.SessionJpaRepository
import com.heymoa.auth.infra.persistence.SignupTicketJpaRepository
import com.heymoa.common.presentation.api.security.AuthProperties
import com.heymoa.support.AbstractE2eTest
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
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
    private val userJpaRepository: UserJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val accountJpaRepository: AccountJpaRepository,
    private val sessionJpaRepository: SessionJpaRepository,
) : AbstractE2eTest() {
    @Test
    fun `정확한 Origin과 가입 티켓으로 가입을 확정하고 인증 쿠키를 발급한다`() {
        val rawToken = "confirm-signup-ticket"
        saveTicket(rawToken = rawToken, issuedAt = Instant.now())

        val response = given()
            .header(HttpHeaders.ORIGIN, "http://localhost:3000")
            .header(HttpHeaders.USER_AGENT, "test-agent")
            .cookie(authProperties.signupTicket.cookie.name, rawToken)
            .body(mapOf("name" to "  가입 사용자  "))
            .post("/v1/auth/signup/confirm")
            .then()
            .statusCode(200)
            .body("data.invitationId", nullValue())
            .extract()

        val cookies = response.headers().getValues(HttpHeaders.SET_COOKIE)
        assertThat(cookies).hasSize(3)
        assertThat(cookies).anyMatch { it.startsWith("access_token=") }
        assertThat(cookies).anyMatch { it.startsWith("refresh_token=") }
        assertThat(cookies).anyMatch { it.startsWith("signup_ticket=") && it.contains("Max-Age=0") }
        val userId = response.path<String>("data.userId")
        val defaultWorkspaceId = response.path<String>("data.defaultWorkspaceId")
        assertThat(userId).hasSize(13)
        assertThat(defaultWorkspaceId).hasSize(13)
        assertThat(userJpaRepository.findById(userId).orElseThrow().name).isEqualTo("가입 사용자")
        assertThat(workspaceJpaRepository.count()).isEqualTo(1)
        assertThat(workspaceMemberJpaRepository.count()).isEqualTo(1)
        assertThat(accountJpaRepository.count()).isEqualTo(1)
        assertThat(sessionJpaRepository.count()).isEqualTo(1)
    }

    @Test
    fun `Origin이 없으면 가입 확정을 거부하고 가입 티켓 쿠키를 유지한다`() {
        val rawToken = "missing-origin-ticket"
        saveTicket(rawToken = rawToken, issuedAt = Instant.now())

        val cookies = given()
            .cookie(authProperties.signupTicket.cookie.name, rawToken)
            .body(mapOf("name" to "가입 사용자"))
            .post("/v1/auth/signup/confirm")
            .then()
            .statusCode(403)
            .body("error.code", equalTo("FORBIDDEN"))
            .extract().headers().getValues(HttpHeaders.SET_COOKIE)

        assertThat(cookies).isEmpty()
        assertThat(userJpaRepository.count()).isZero()
    }

    @Test
    fun `잘못된 이름은 400이고 가입 티켓 쿠키를 유지한다`() {
        val rawToken = "invalid-name-ticket"
        saveTicket(rawToken = rawToken, issuedAt = Instant.now())

        val cookies = given()
            .header(HttpHeaders.ORIGIN, "http://localhost:3000")
            .cookie(authProperties.signupTicket.cookie.name, rawToken)
            .body(mapOf("name" to "   "))
            .post("/v1/auth/signup/confirm")
            .then()
            .statusCode(400)
            .body("error.code", equalTo("BAD_REQUEST"))
            .extract().headers().getValues(HttpHeaders.SET_COOKIE)

        assertThat(cookies).isEmpty()
        assertThat(userJpaRepository.count()).isZero()
    }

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
