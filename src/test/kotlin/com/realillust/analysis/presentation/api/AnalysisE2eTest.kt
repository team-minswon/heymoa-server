package com.realillust.analysis.presentation.api

import com.realillust.analysis.application.AnalysisRepository
import com.realillust.analysis.application.UsagePeriodRepository
import com.realillust.analysis.domain.UsagePeriod
import com.realillust.apikey.application.ApiKeyRepository
import com.realillust.apikey.application.CreateApiKeyService
import com.realillust.apikey.application.RevokeApiKeyService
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
    private val createApiKeyService: CreateApiKeyService,
    private val revokeApiKeyService: RevokeApiKeyService,
    private val analysisRepository: AnalysisRepository,
    private val usagePeriodRepository: UsagePeriodRepository,
    private val clock: Clock,
) : AbstractE2eTest() {

    @Test
    fun `활성 API 키로 분석 접수 기록을 생성한다`() {
        val owner = createUser("analysis-e2e@example.com")
        val organization = createOrganization(owner, "org_analysise2e")
        val createdKey = createApiKeyService(owner.id, organization.publicId, "Analysis key")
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
        assertThat(saved?.requestPayload?.get("input")?.get("value")?.asText()).isEqualTo("sample")
    }

    @Test
    fun `API 키가 없으면 분석 접수 기록을 생성할 수 없다`() {
        RestAssured.given()
            .body("""{"input":{"kind":"untyped"}}""")
            .post("/v1/analyses")
            .then()
            .statusCode(HttpStatus.UNAUTHORIZED.value())
            .body("success", equalTo(false))
            .body("error.code", equalTo("API_KEY_AUTHENTICATION_FAILED"))
    }

    @Test
    fun `유효하지 않은 API 키는 분석 접수 기록을 생성할 수 없다`() {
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
    fun `폐기된 API 키는 분석 접수 기록을 생성할 수 없다`() {
        val owner = createUser("analysis-revoked-e2e@example.com")
        val organization = createOrganization(owner, "org_analysisrevokede2e")
        val createdKey = createApiKeyService(owner.id, organization.publicId, "Revoked analysis key")
        revokeApiKeyService(owner.id, organization.publicId, createdKey.id)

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
    fun `JSON 객체가 아니면 분석 접수 기록을 생성할 수 없다`() {
        val owner = createUser("analysis-invalid-e2e@example.com")
        val organization = createOrganization(owner, "org_analysisinvalide2e")
        val createdKey = createApiKeyService(owner.id, organization.publicId, "Analysis key")

        RestAssured.given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer ${createdKey.secretKey}")
            .body("""["not-an-object"]""")
            .post("/v1/analyses")
            .then()
            .statusCode(HttpStatus.BAD_REQUEST.value())
            .body("success", equalTo(false))
    }

    @Test
    fun `월간 사용량 한도를 초과하면 분석 접수 기록을 생성할 수 없다`() {
        val owner = createUser("analysis-quota-e2e@example.com")
        val organization = createOrganization(owner, "org_analysisquotae2e")
        val createdKey = createApiKeyService(owner.id, organization.publicId, "Analysis key")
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
