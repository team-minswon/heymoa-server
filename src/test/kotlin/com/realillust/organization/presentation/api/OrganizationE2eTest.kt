package com.realillust.organization.presentation.api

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
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import java.time.Instant

class OrganizationE2eTest(
    private val userRepository: UserRepository,
    private val onboardingProfileRepository: OnboardingProfileRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val tokenProvider: TokenProvider,
    private val authProperties: AuthProperties,
) : AbstractE2eTest() {

    @Test
    fun `온보딩 미완료 사용자는 조직 API를 사용할 수 없다`() {
        val user = userRepository.save(
            User(
                name = "Locked Organization User",
                email = "locked-organization@example.com",
                emailVerified = true,
                image = null,
            ),
        )

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(user))
            .get("/v1/organizations")
            .then()
            .statusCode(HttpStatus.FORBIDDEN.value())
            .body("success", equalTo(false))
            .body("error.code", equalTo("ONBOARDING_REQUIRED"))
    }

    @Test
    fun `내 조직 목록을 조회한다`() {
        val owner = createUser("owner-e2e-list@example.com")
        createOrganizationFixture(owner, "org_e2elist1", "E2E list organization")

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(owner))
            .get("/v1/organizations")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("success", equalTo(true))
            .body("data[0].publicId", equalTo("org_e2elist1"))
            .body("data[0].role", equalTo("OWNER"))
            .body("data[0].planCode", equalTo("FREE"))
    }

    @Test
    fun `조직 상세를 조회한다`() {
        val owner = createUser("owner-e2e-detail@example.com")
        createOrganizationFixture(owner, "org_e2edetail", "E2E detail organization")

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(owner))
            .get("/v1/organizations/org_e2edetail")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("success", equalTo(true))
            .body("data.publicId", equalTo("org_e2edetail"))
            .body("data.memberCount", equalTo(1))
    }

    @Test
    fun `권한 없는 조직 상세 조회는 찾을 수 없음으로 응답한다`() {
        val owner = createUser("owner-e2e-hidden@example.com")
        val otherUser = createUser("other-e2e-hidden@example.com")
        createOrganizationFixture(owner, "org_e2ehidden", "E2E hidden organization")

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(otherUser))
            .get("/v1/organizations/org_e2ehidden")
            .then()
            .statusCode(HttpStatus.NOT_FOUND.value())
            .body("success", equalTo(false))
    }

    @Test
    fun `조직 멤버 목록을 조회한다`() {
        val owner = createUser("owner-e2e-members@example.com")
        createOrganizationFixture(owner, "org_e2emember", "E2E member organization")

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(owner))
            .get("/v1/organizations/org_e2emember/members")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("success", equalTo(true))
            .body("data[0].email", equalTo("owner-e2e-members@example.com"))
    }

    @Test
    fun `소유자는 조직 이름을 수정한다`() {
        val owner = createUser("owner-e2e-rename@example.com")
        createOrganizationFixture(owner, "org_e2erename", "E2E old organization")

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(owner))
            .body("""{"name":"Realillust API Lab"}""")
            .patch("/v1/organizations/org_e2erename")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("success", equalTo(true))
            .body("data.name", equalTo("Realillust API Lab"))
    }

    @Test
    fun `소유자가 아닌 사용자의 조직 이름 수정은 거부된다`() {
        val member = createUser("member-e2e-rename@example.com")
        createOrganizationFixture(member, "org_e2eforbid", "E2E forbidden organization", OrganizationRole.MEMBER)

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(member))
            .body("""{"name":"Nope"}""")
            .patch("/v1/organizations/org_e2eforbid")
            .then()
            .statusCode(HttpStatus.FORBIDDEN.value())
            .body("success", equalTo(false))
    }

    private fun accessTokenFor(user: User): String = tokenProvider.issueAccessToken(user.id).token

    private fun createUser(email: String, name: String = "김민수"): User {
        val user = userRepository.save(
            User(
                name = name,
                email = email,
                emailVerified = true,
                image = "https://example.com/$email.png",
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

    private fun createOrganizationFixture(
        user: User,
        publicId: String,
        name: String,
        role: OrganizationRole = OrganizationRole.OWNER,
    ): Organization {
        val organization = organizationRepository.save(Organization(publicId = publicId, name = name))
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
}
