package com.realillust.analysis.presentation

import com.realillust.analysis.application.AnalysisRepository
import com.realillust.analysis.application.UsagePeriodRepository
import com.realillust.analysis.domain.UsagePeriod
import com.realillust.apikey.application.ApiKeyRepository
import com.realillust.apikey.application.ApiKeyService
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
import org.hamcrest.Matchers.matchesPattern
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset

class AnalysisE2eTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val apiKeyService: ApiKeyService,
    private val analysisRepository: AnalysisRepository,
    private val usagePeriodRepository: UsagePeriodRepository,
    private val clock: Clock,
) : AbstractE2eTest() {

    @Test
    fun `active API key로 analysis receipt를 생성한다`() {
        val owner = createUser("analysis-e2e@example.com")
        val organization = createOrganization(owner, "org_analysise2e")
        val createdKey = apiKeyService.createApiKey(owner.id, organization.publicId, "Analysis key")
        val apiKey = requireNotNull(apiKeyRepository.findByKeyId(createdKey.id))

        val analysisId = RestAssured.given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer ${createdKey.secretKey}")
            .body("""{"input":{"kind":"untyped","value":"sample"}}""")
            .post("/v1/analyses")
            .then()
            .statusCode(HttpStatus.ACCEPTED.value())
            .body("success", equalTo(true))
            .body("data.analysisId", matchesPattern("[0-9a-fA-F-]{36}"))
            .body("data.status", equalTo("RECEIVED"))
            .extract()
            .path<String>("data.analysisId")

        val saved = analysisRepository.findByPublicId(java.util.UUID.fromString(analysisId))
        assertThat(saved).isNotNull
        assertThat(saved?.organizationId).isEqualTo(organization.id)
        assertThat(saved?.apiKeyId).isEqualTo(apiKey.id)
        assertThat(saved?.requestPayload?.get("input")?.get("value")?.asString()).isEqualTo("sample")
    }

    @Test
    fun `API key가 없으면 analysis receipt를 생성할 수 없다`() {
        RestAssured.given()
            .body("""{"input":{"kind":"untyped"}}""")
            .post("/v1/analyses")
            .then()
            .statusCode(HttpStatus.UNAUTHORIZED.value())
            .body("success", equalTo(false))
            .body("error.code", equalTo("API_KEY_AUTHENTICATION_FAILED"))
    }

    @Test
    fun `유효하지 않은 API key는 analysis receipt를 생성할 수 없다`() {
        RestAssured.given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer sk_live_invalid")
            .body("""{"input":{"kind":"untyped"}}""")
            .post("/v1/analyses")
            .then()
            .statusCode(HttpStatus.UNAUTHORIZED.value())
            .body("success", equalTo(false))
            .body("error.code", equalTo("API_KEY_AUTHENTICATION_FAILED"))
    }

    @Test
    fun `폐기된 API key는 analysis receipt를 생성할 수 없다`() {
        val owner = createUser("analysis-revoked-e2e@example.com")
        val organization = createOrganization(owner, "org_analysisrevokede2e")
        val createdKey = apiKeyService.createApiKey(owner.id, organization.publicId, "Revoked analysis key")
        apiKeyService.revokeApiKey(owner.id, organization.publicId, createdKey.id)

        RestAssured.given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer ${createdKey.secretKey}")
            .body("""{"input":{"kind":"untyped"}}""")
            .post("/v1/analyses")
            .then()
            .statusCode(HttpStatus.UNAUTHORIZED.value())
            .body("success", equalTo(false))
            .body("error.code", equalTo("API_KEY_AUTHENTICATION_FAILED"))
    }

    @Test
    fun `JSON object가 아니면 analysis receipt를 생성할 수 없다`() {
        val owner = createUser("analysis-invalid-e2e@example.com")
        val organization = createOrganization(owner, "org_analysisinvalide2e")
        val createdKey = apiKeyService.createApiKey(owner.id, organization.publicId, "Analysis key")

        RestAssured.given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer ${createdKey.secretKey}")
            .body("""["not-an-object"]""")
            .post("/v1/analyses")
            .then()
            .statusCode(HttpStatus.BAD_REQUEST.value())
            .body("success", equalTo(false))
    }

    @Test
    fun `월간 quota를 초과하면 analysis receipt를 생성할 수 없다`() {
        val owner = createUser("analysis-quota-e2e@example.com")
        val organization = createOrganization(owner, "org_analysisquotae2e")
        val createdKey = apiKeyService.createApiKey(owner.id, organization.publicId, "Analysis key")
        usagePeriodRepository.save(
            UsagePeriod(
                organizationId = organization.id,
                periodStart = currentPeriodStart(),
                periodEnd = currentPeriodEnd(),
                limitCount = 100,
                usedCount = 100,
                reservedCount = 0,
            ),
        )

        RestAssured.given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer ${createdKey.secretKey}")
            .body("""{"input":{"kind":"untyped"}}""")
            .post("/v1/analyses")
            .then()
            .statusCode(HttpStatus.PAYMENT_REQUIRED.value())
            .body("success", equalTo(false))
            .body("error.code", equalTo("QUOTA_EXCEEDED"))
    }

    private fun createUser(email: String): User = userRepository.save(
        User(name = "Analysis E2E User", email = email, emailVerified = true, image = null),
    )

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
