package com.realillust.analysis.presentation.api

import com.fasterxml.jackson.databind.ObjectMapper
import com.realillust.analysis.application.AnalysisRepository
import com.realillust.analysis.domain.Analysis
import com.realillust.analysis.domain.AnalysisSource
import com.realillust.analysis.domain.AnalysisStatus
import com.realillust.apikey.application.ApiKeyRepository
import com.realillust.apikey.application.CreateApiKeyService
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
import org.hamcrest.Matchers.hasSize
import org.hamcrest.Matchers.notNullValue
import org.junit.jupiter.api.Test
import org.springframework.http.HttpStatus
import java.time.Instant
import java.util.UUID

class OrganizationAnalysisE2eTest(
    private val userRepository: UserRepository,
    private val onboardingProfileRepository: OnboardingProfileRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val createApiKeyService: CreateApiKeyService,
    private val analysisRepository: AnalysisRepository,
    private val tokenProvider: TokenProvider,
    private val authProperties: AuthProperties,
    private val objectMapper: ObjectMapper,
) : AbstractE2eTest() {

    @Test
    fun `조직 멤버는 분석 목록을 cursor 형식으로 조회한다`() {
        val owner = createUser("organization-analysis-list@example.com")
        val organization = createOrganization(owner, "org_analysisliste2e")
        val apiKey = createApiKey(owner, organization)
        saveAnalysis(organization.id, apiKey.id, AnalysisStatus.RECEIVED)
        val latest = saveAnalysis(organization.id, apiKey.id, AnalysisStatus.SUCCEEDED)

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(owner))
            .queryParam("limit", 1)
            .get("/v1/organizations/org_analysisliste2e/analyses")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("success", equalTo(true))
            .body("data.items", hasSize<Int>(1))
            .body("data.items[0].analysisId", equalTo(latest.publicId.toString()))
            .body("data.items[0].status", equalTo("SUCCEEDED"))
            .body("data.hasNext", equalTo(true))
            .body("data.size", equalTo(1))
            .body("data.lastCursor", notNullValue())
    }

    @Test
    fun `조직 멤버는 분석 목록을 상태와 API 키로 필터링한다`() {
        val owner = createUser("organization-analysis-filter@example.com")
        val organization = createOrganization(owner, "org_analysisfiltere2e")
        val targetApiKey = createApiKey(owner, organization, "Target key")
        val otherApiKey = createApiKey(owner, organization, "Other key")
        val target = saveAnalysis(organization.id, targetApiKey.id, AnalysisStatus.FAILED)
        saveAnalysis(organization.id, targetApiKey.id, AnalysisStatus.SUCCEEDED)
        saveAnalysis(organization.id, otherApiKey.id, AnalysisStatus.FAILED)

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(owner))
            .queryParam("status", "failed")
            .queryParam("apiKeyId", targetApiKey.id)
            .get("/v1/organizations/org_analysisfiltere2e/analyses")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("data.items", hasSize<Int>(1))
            .body("data.items[0].analysisId", equalTo(target.publicId.toString()))
    }

    @Test
    fun `다른 조직 멤버는 분석 목록을 조회할 수 없다`() {
        val owner = createUser("organization-analysis-owner@example.com")
        val other = createUser("organization-analysis-other@example.com")
        val organization = createOrganization(owner, "org_analysishiddene2e")
        val apiKey = createApiKey(owner, organization)
        saveAnalysis(organization.id, apiKey.id, AnalysisStatus.RECEIVED)

        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessTokenFor(other))
            .get("/v1/organizations/org_analysishiddene2e/analyses")
            .then()
            .statusCode(HttpStatus.NOT_FOUND.value())
            .body("success", equalTo(false))
    }

    private fun accessTokenFor(user: User): String = tokenProvider.issueAccessToken(user.id).token

    private fun createUser(email: String): User {
        val user = userRepository.save(
            User(name = "Organization Analysis User", email = email, emailVerified = true, image = null),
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

    private fun createApiKey(user: User, organization: Organization, name: String = "Analysis key") =
        requireNotNull(apiKeyRepository.findByKeyId(createApiKeyService(user.id, organization.publicId, name).id))

    private fun saveAnalysis(organizationId: Long, apiKeyId: Long, status: AnalysisStatus): Analysis =
        analysisRepository.save(
            Analysis(
                publicId = UUID.randomUUID(),
                organizationId = organizationId,
                apiKeyId = apiKeyId,
                source = AnalysisSource.API,
                status = status,
                requestPayload = objectMapper.readTree("""{"input":{"kind":"untyped"}}"""),
            ),
        )
}
