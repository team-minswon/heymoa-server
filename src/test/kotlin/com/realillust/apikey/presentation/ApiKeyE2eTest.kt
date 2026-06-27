package com.realillust.apikey.presentation

import com.realillust.apikey.application.ApiKeyRepository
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
import io.restassured.RestAssured
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.notNullValue
import org.hamcrest.Matchers.startsWith
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import java.time.Instant

class ApiKeyE2eTest(
    private val userRepository: UserRepository,
    private val onboardingProfileRepository: OnboardingProfileRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val tokenProvider: TokenProvider,
    private val authProperties: AuthProperties,
) : AbstractE2eTest() {

    @Test
    fun `owner는 API key를 생성하고 목록에서 masked key를 조회한다`() {
        val owner = createUser("apikey-e2e-owner@example.com")
        createOrganization(owner, "org_apikeye2e")

        val keyId = RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(owner))
            .body("""{"name":"Production"}""")
            .post("/v1/organizations/org_apikeye2e/api-keys")
            .then()
            .statusCode(HttpStatus.CREATED.value())
            .body("success", equalTo(true))
            .body("data.id", startsWith("key_"))
            .body("data.name", equalTo("Production"))
            .body("data.secretKey", startsWith("sk_live_"))
            .body("data.maskedKey", startsWith("sk_live_..."))
            .extract()
            .path<String>("data.id")

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(owner))
            .get("/v1/organizations/org_apikeye2e/api-keys")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("success", equalTo(true))
            .body("data.items[0].id", equalTo(keyId))
            .body("data.items[0].name", equalTo("Production"))
            .body("data.items[0].secretKey", equalTo(null))
            .body("data.items[0].maskedKey", startsWith("sk_live_..."))
            .body("data.items[0].createdBy.name", equalTo("API Key E2E User"))
    }

    @Test
    fun `blank name은 Untitled key로 생성된다`() {
        val owner = createUser("apikey-e2e-blank@example.com")
        createOrganization(owner, "org_apikeyblanke2e")

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(owner))
            .body("""{"name":" "}""")
            .post("/v1/organizations/org_apikeyblanke2e/api-keys")
            .then()
            .statusCode(HttpStatus.CREATED.value())
            .body("data.name", equalTo("Untitled key"))
    }

    @Test
    fun `owner는 API key 이름을 수정하고 폐기한다`() {
        val owner = createUser("apikey-e2e-update@example.com")
        createOrganization(owner, "org_apikeyupdatee2e")
        val keyId = RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(owner))
            .body("""{"name":"Old"}""")
            .post("/v1/organizations/org_apikeyupdatee2e/api-keys")
            .then()
            .extract()
            .path<String>("data.id")

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(owner))
            .body("""{"name":"CI"}""")
            .patch("/v1/organizations/org_apikeyupdatee2e/api-keys/$keyId")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("data.name", equalTo("CI"))

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(owner))
            .post("/v1/organizations/org_apikeyupdatee2e/api-keys/$keyId/revoke")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("data.status", equalTo("REVOKED"))

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(owner))
            .queryParam("status", "revoked")
            .get("/v1/organizations/org_apikeyupdatee2e/api-keys")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("data.items[0].id", equalTo(keyId))
            .body("data.items[0].status", equalTo("REVOKED"))
    }

    @Test
    fun `소유자가 아닌 멤버는 API key를 생성할 수 없다`() {
        val member = createUser("apikey-e2e-member@example.com")
        createOrganization(member, "org_apikeymembere2e", OrganizationRole.MEMBER)

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(member))
            .body("""{"name":"Nope"}""")
            .post("/v1/organizations/org_apikeymembere2e/api-keys")
            .then()
            .statusCode(HttpStatus.FORBIDDEN.value())
            .body("success", equalTo(false))
    }

    @Test
    fun `API key 원문은 DB에 저장되지 않는다`() {
        val owner = createUser("apikey-e2e-secret@example.com")
        createOrganization(owner, "org_apikeysecrete2e")

        val response = RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(owner))
            .body("""{"name":"Secret"}""")
            .post("/v1/organizations/org_apikeysecrete2e/api-keys")
            .then()
            .statusCode(HttpStatus.CREATED.value())
            .body("data.secretKey", notNullValue())
            .extract()

        val keyId = response.path<String>("data.id")
        val secretKey = response.path<String>("data.secretKey")
        val saved = apiKeyRepository.findByKeyId(keyId)

        assertThat(saved?.secretKeyHash).isNotEqualTo(secretKey)
        assertThat(saved?.secretSuffix).isEqualTo(secretKey.takeLast(4))
    }

    private fun accessTokenFor(user: User): String = tokenProvider.issueAccessToken(user.id).token

    private fun createUser(email: String): User {
        val user = userRepository.save(
            User(
                name = "API Key E2E User",
                email = email,
                emailVerified = true,
                image = null,
            ),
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

    private fun createOrganization(
        user: User,
        publicId: String,
        role: OrganizationRole = OrganizationRole.OWNER,
    ): Organization {
        val organization = organizationRepository.save(
            Organization(publicId = publicId, name = "$publicId organization"),
        )
        organizationMemberRepository.save(
            OrganizationMember(organizationId = organization.id, userId = user.id, role = role),
        )
        organizationEntitlementRepository.save(
            OrganizationEntitlement(organizationId = organization.id, planCode = PlanCode.FREE),
        )
        return organization
    }
}
