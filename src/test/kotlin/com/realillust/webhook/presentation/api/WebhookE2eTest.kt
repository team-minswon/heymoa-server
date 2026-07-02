package com.realillust.webhook.presentation.api

import com.realillust.auth.application.AuthProperties
import com.realillust.auth.application.TokenProvider
import com.realillust.onboarding.application.OnboardingProfileRepository
import com.realillust.onboarding.domain.OnboardingProfile
import com.realillust.organization.application.OrganizationEntitlementRepository
import com.realillust.organization.application.OrganizationMemberRepository
import com.realillust.organization.application.OrganizationRepository
import com.realillust.organization.domain.Organization
import com.realillust.organization.domain.OrganizationEntitlement
import com.realillust.organization.domain.OrganizationMember
import com.realillust.organization.domain.OrganizationRole
import com.realillust.organization.domain.PlanCode
import com.realillust.support.AbstractE2eTest
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import com.realillust.webhook.application.WebhookEndpointRepository
import com.realillust.webhook.domain.WebhookEndpoint
import io.restassured.RestAssured
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasSize
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import java.time.Instant
import java.util.*

class WebhookE2eTest(
    private val userRepository: UserRepository,
    private val onboardingProfileRepository: OnboardingProfileRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val webhookEndpointRepository: WebhookEndpointRepository,
    private val tokenProvider: TokenProvider,
    private val authProperties: AuthProperties,
) : AbstractE2eTest() {

    @Test
    fun `조직 멤버는 웹훅을 생성할 수 있다`() {
        val owner = createUser("webhook-create@example.com")
        createOrganizationFixture(owner, "org_webhookcreate")

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(owner))
            .body("""{"url":"https://example.com/webhooks","enabled":true,"secret":"secret"}""")
            .post("/v1/organizations/org_webhookcreate/webhooks")
            .then()
            .statusCode(HttpStatus.CREATED.value())
            .body("success", equalTo(true))
            .body("data.url", equalTo("https://example.com/webhooks"))
            .body("data.enabled", equalTo(true))
            .body("data.hasSecret", equalTo(true))
    }

    @Test
    fun `조직 멤버는 웹훅 목록을 조회할 수 있다`() {
        val owner = createUser("webhook-list@example.com")
        val organization = createOrganizationFixture(owner, "org_webhooklist")
        saveEndpoint(organization.id, "https://example.com/a")

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(owner))
            .get("/v1/organizations/org_webhooklist/webhooks")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("success", equalTo(true))
            .body("data", hasSize<Int>(1))
            .body("data[0].url", equalTo("https://example.com/a"))
    }

    @Test
    fun `조직 멤버는 활성화된 웹훅만 필터링해서 조회할 수 있다`() {
        val owner = createUser("webhook-enabled-filter@example.com")
        val organization = createOrganizationFixture(owner, "org_webhookenabledfilter")
        saveEndpoint(organization.id, "https://example.com/enabled")
        webhookEndpointRepository.save(
            WebhookEndpoint(
                publicId = UUID.randomUUID(),
                organizationId = organization.id,
                url = "https://example.com/disabled",
                secret = null,
                enabled = false,
            ),
        )

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(owner))
            .queryParam("enabled", true)
            .get("/v1/organizations/org_webhookenabledfilter/webhooks")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("data", hasSize<Int>(1))
            .body("data[0].url", equalTo("https://example.com/enabled"))
    }

    @Test
    fun `조직 멤버는 웹훅 URL 활성 여부와 비밀 키를 수정할 수 있다`() {
        val owner = createUser("webhook-update@example.com")
        val organization = createOrganizationFixture(owner, "org_webhookupdate")
        val endpoint = saveEndpoint(organization.id, "https://example.com/old")

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(owner))
            .body("""{"url":"https://example.com/new","enabled":false,"secret":"new-secret"}""")
            .patch("/v1/organizations/org_webhookupdate/webhooks/${endpoint.publicId}")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("success", equalTo(true))
            .body("data.url", equalTo("https://example.com/new"))
            .body("data.enabled", equalTo(false))
            .body("data.hasSecret", equalTo(true))
    }

    @Test
    fun `조직 멤버는 웹훅을 삭제할 수 있다`() {
        val owner = createUser("webhook-delete@example.com")
        val organization = createOrganizationFixture(owner, "org_webhookdelete")
        val endpoint = saveEndpoint(organization.id, "https://example.com/delete")

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(owner))
            .delete("/v1/organizations/org_webhookdelete/webhooks/${endpoint.publicId}")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("success", equalTo(true))

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(owner))
            .get("/v1/organizations/org_webhookdelete/webhooks")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("data", hasSize<Int>(0))
    }

    @Test
    fun `조직 멤버가 아니면 조직 웹훅 조회에서 404를 받는다`() {
        val owner = createUser("webhook-owner-hidden@example.com")
        val other = createUser("webhook-other-hidden@example.com")
        createOrganizationFixture(owner, "org_webhookhidden")

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(other))
            .body("""{"url":"https://example.com/webhooks","enabled":true}""")
            .post("/v1/organizations/org_webhookhidden/webhooks")
            .then()
            .statusCode(HttpStatus.NOT_FOUND.value())
            .body("success", equalTo(false))
    }

    private fun accessTokenFor(user: User): String = tokenProvider.issueAccessToken(user.id).token

    private fun createUser(email: String): User {
        val user = userRepository.save(
            User(name = "Webhook User", email = email, emailVerified = true, image = null),
        )
        onboardingProfileRepository.save(
            OnboardingProfile(
                userId = user.id,
                acquisitionSource = "검색",
                userType = "개발자",
                primaryUseCase = "API 연동",
                completedAt = Instant.now(),
            ),
        )
        return user
    }

    private fun createOrganizationFixture(
        user: User,
        publicId: String,
        role: OrganizationRole = OrganizationRole.OWNER,
    ): Organization {
        val organization = organizationRepository.save(
            Organization(publicId = publicId, name = "$publicId organization"),
        )
        organizationMemberRepository.save(
            OrganizationMember(
                organizationId = organization.id,
                userId = user.id,
                role = role,
            ),
        )
        organizationEntitlementRepository.save(
            OrganizationEntitlement(
                organizationId = organization.id,
                planCode = PlanCode.FREE,
            ),
        )
        return organization
    }

    private fun saveEndpoint(organizationId: Long, url: String): WebhookEndpoint = webhookEndpointRepository.save(
        WebhookEndpoint(
            publicId = UUID.randomUUID(),
            organizationId = organizationId,
            url = url,
            secret = null,
            enabled = true,
        ),
    )
}
