package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.application.UsagePeriodRepository
import com.heymoa.analysis.domain.UsagePeriod
import com.heymoa.auth.application.AuthProperties
import com.heymoa.auth.application.TokenProvider
import com.heymoa.onboarding.application.OnboardingProfileRepository
import com.heymoa.onboarding.domain.OnboardingProfile
import com.heymoa.organization.application.OrganizationEntitlementRepository
import com.heymoa.organization.application.OrganizationMemberRepository
import com.heymoa.organization.application.OrganizationRepository
import com.heymoa.organization.domain.Organization
import com.heymoa.organization.domain.OrganizationEntitlement
import com.heymoa.organization.domain.OrganizationMember
import com.heymoa.organization.domain.OrganizationRole
import com.heymoa.organization.domain.PlanCode
import com.heymoa.support.AbstractE2eTest
import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import io.restassured.RestAssured
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset

class OrganizationUsageE2eTest(
    private val userRepository: UserRepository,
    private val onboardingProfileRepository: OnboardingProfileRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val usagePeriodRepository: UsagePeriodRepository,
    private val tokenProvider: TokenProvider,
    private val authProperties: AuthProperties,
    private val clock: Clock,
) : AbstractE2eTest() {

    @Test
    fun `사용량 row가 없어도 조회 중 row를 생성하지 않고 0 사용량을 반환한다`() {
        val owner = createUser("organization-usage-empty@example.com")
        val organization = createOrganization(owner, "org_usageemptye2e")

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(owner))
            .get("/v1/organizations/org_usageemptye2e/usage/current")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("success", equalTo(true))
            .body("data.limitCount", equalTo(100))
            .body("data.usedCount", equalTo(0))
            .body("data.reservedCount", equalTo(0))
            .body("data.remainingCount", equalTo(100))

        val saved = usagePeriodRepository.findByOrganizationIdAndPeriod(
            organizationId = organization.id,
            periodStart = currentPeriodStart(),
            periodEnd = currentPeriodEnd(),
        )
        assertThat(saved).isNull()
    }

    @Test
    fun `현재 월 사용량 요약을 조회한다`() {
        val owner = createUser("organization-usage-current@example.com")
        val organization = createOrganization(owner, "org_usagecurrente2e")
        usagePeriodRepository.save(
            UsagePeriod(
                organizationId = organization.id,
                periodStart = currentPeriodStart(),
                periodEnd = currentPeriodEnd(),
                limitCount = 100,
                usedCount = 40,
                reservedCount = 2,
            ),
        )

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(owner))
            .get("/v1/organizations/org_usagecurrente2e/usage/current")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("data.limitCount", equalTo(100))
            .body("data.usedCount", equalTo(40))
            .body("data.reservedCount", equalTo(2))
            .body("data.remainingCount", equalTo(58))
    }

    private fun accessTokenFor(user: User): String = tokenProvider.issueAccessToken(user.id).token

    private fun createUser(email: String): User {
        val user = userRepository.save(
            User(name = "Organization Usage User", email = email, emailVerified = true, image = null),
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

    private fun createOrganization(user: User, publicId: String): Organization {
        val organization = organizationRepository.save(
            Organization(publicId = publicId, name = "$publicId organization"),
        )
        organizationMemberRepository.save(
            OrganizationMember(organizationId = organization.id, userId = user.id, role = OrganizationRole.OWNER),
        )
        organizationEntitlementRepository.save(
            OrganizationEntitlement(organizationId = organization.id, planCode = PlanCode.FREE),
        )
        return organization
    }

    private fun currentPeriodStart(): Instant = YearMonth.now(clock).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC)

    private fun currentPeriodEnd(): Instant =
        YearMonth.now(clock).plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC)
}
