@file:Suppress("ktlint:standard:function-naming")

package com.realillust.acceptance

import com.realillust.analysis.application.AnalysisRepository
import com.realillust.analysis.application.UsagePeriodRepository
import com.realillust.analysis.domain.Analysis
import com.realillust.analysis.domain.AnalysisStatus
import com.realillust.analysis.domain.UsagePeriod
import com.realillust.analysis.infra.persistence.AnalysisJobJpaRepository
import com.realillust.analysis.infra.persistence.AnalysisUsageReservationJpaRepository
import com.realillust.apikey.application.ApiKeyRepository
import com.realillust.auth.application.AuthProperties
import com.realillust.auth.application.TokenProvider
import com.realillust.idempotency.application.IdempotencyKeyRepository
import com.realillust.idempotency.domain.IdempotencyKey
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
import com.realillust.webhook.domain.WebhookDelivery
import com.realillust.webhook.domain.WebhookDeliveryStatus
import com.realillust.webhook.infra.persistence.WebhookAttemptJpaRepository
import com.realillust.webhook.infra.persistence.WebhookDeliveryJpaRepository
import io.restassured.RestAssured
import io.restassured.response.Response
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.greaterThanOrEqualTo
import org.hamcrest.Matchers.hasSize
import org.hamcrest.Matchers.notNullValue
import org.hamcrest.Matchers.startsWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.*

abstract class AcceptanceSupport : AbstractE2eTest() {

    @Autowired
    protected lateinit var userRepository: UserRepository

    @Autowired
    protected lateinit var onboardingProfileRepository: OnboardingProfileRepository

    @Autowired
    protected lateinit var organizationRepository: OrganizationRepository

    @Autowired
    protected lateinit var organizationMemberRepository: OrganizationMemberRepository

    @Autowired
    protected lateinit var organizationEntitlementRepository: OrganizationEntitlementRepository

    @Autowired
    protected lateinit var tokenProvider: TokenProvider

    @Autowired
    protected lateinit var authProperties: AuthProperties

    @Autowired
    protected lateinit var apiKeyRepository: ApiKeyRepository

    @Autowired
    protected lateinit var analysisRepository: AnalysisRepository

    @Autowired
    protected lateinit var usagePeriodRepository: UsagePeriodRepository

    @Autowired
    protected lateinit var analysisJobJpaRepository: AnalysisJobJpaRepository

    @Autowired
    protected lateinit var analysisUsageReservationJpaRepository: AnalysisUsageReservationJpaRepository

    @Autowired
    protected lateinit var webhookDeliveryJpaRepository: WebhookDeliveryJpaRepository

    @Autowired
    protected lateinit var webhookAttemptJpaRepository: WebhookAttemptJpaRepository

    @Autowired
    protected lateinit var idempotencyKeyRepository: IdempotencyKeyRepository

    @Autowired
    protected lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    protected lateinit var clock: Clock

    protected data class DashboardUserFixture(val user: User, val accessToken: String, val organization: Organization)

    protected data class CreatedApiKey(val id: String, val secretKey: String, val databaseId: Long)

    protected fun prepareOnboardingRequiredDashboardUser(
        email: String,
        organizationPublicId: String,
    ): DashboardUserFixture {
        val user = userRepository.save(
            User(
                name = "Acceptance User",
                email = email,
                emailVerified = true,
                image = null,
            ),
        )
        val organization = createOrganization(user, organizationPublicId)
        return DashboardUserFixture(
            user = user,
            accessToken = issueAccessToken(user),
            organization = organization,
        )
    }

    protected fun prepareOnboardingCompletedDashboardUser(
        email: String,
        organizationPublicId: String,
    ): DashboardUserFixture {
        val fixture = prepareOnboardingRequiredDashboardUser(email, organizationPublicId)
        saveOnboardingProfile(fixture.user)
        return fixture
    }

    protected fun issueAccessToken(user: User): String = tokenProvider.issueAccessToken(user.id).token

    protected fun 온보딩_프로필을_제출한다(accessToken: String) {
        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessToken)
            .body(
                """
                {
                  "acquisitionSource": "검색",
                  "userType": "개발자",
                  "primaryUseCase": "API 연동"
                }
                """.trimIndent(),
            )
            .post("/v1/onboarding/profile")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("success", equalTo(true))
            .body("data.onboardingCompleted", equalTo(true))
    }

    protected fun 내_정보에서_온보딩_완료를_확인한다(accessToken: String) {
        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessToken)
            .get("/v1/users/me")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("success", equalTo(true))
            .body("data.onboardingCompleted", equalTo(true))
    }

    protected fun 내_조직_목록을_조회해서_확인한다(accessToken: String, organizationPublicId: String) {
        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessToken)
            .get("/v1/organizations")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("success", equalTo(true))
            .body("data", hasSize<Int>(1))
            .body("data[0].publicId", equalTo(organizationPublicId))
            .body("data[0].role", equalTo("OWNER"))
            .body("data[0].planCode", equalTo("FREE"))
    }

    protected fun api_키를_생성한다(accessToken: String, organizationPublicId: String, name: String): CreatedApiKey {
        val response = RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessToken)
            .body("""{"name":"$name"}""")
            .post("/v1/organizations/$organizationPublicId/api-keys")
            .then()
            .statusCode(HttpStatus.CREATED.value())
            .body("success", equalTo(true))
            .body("data.id", startsWith("key_"))
            .body("data.secretKey", startsWith("sk_live_"))
            .extract()

        val keyId = response.path<String>("data.id")
        val secretKey = response.path<String>("data.secretKey")
        val apiKey = requireNotNull(apiKeyRepository.findByKeyId(keyId))
        return CreatedApiKey(id = keyId, secretKey = secretKey, databaseId = apiKey.id)
    }

    protected fun api_키_목록에서_생성된_키를_확인한다(
        accessToken: String,
        organizationPublicId: String,
        createdApiKey: CreatedApiKey,
    ) {
        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessToken)
            .get("/v1/organizations/$organizationPublicId/api-keys")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("success", equalTo(true))
            .body("data.items", hasSize<Int>(1))
            .body("data.items[0].id", equalTo(createdApiKey.id))
            .body("data.items[0].secretKey", equalTo(null))
            .body("data.items[0].maskedKey", startsWith("sk_live_..."))
    }

    protected fun 웹훅_엔드포인트를_등록한다(accessToken: String, organizationPublicId: String): String = RestAssured.given()
        .cookie(authProperties.accessToken.cookie.name, accessToken)
        .body(
            """
                {
                  "url": "https://example.com/webhooks/realillust",
                  "enabled": true,
                  "secret": "acceptance-secret"
                }
            """.trimIndent(),
        )
        .post("/v1/organizations/$organizationPublicId/webhooks")
        .then()
        .statusCode(HttpStatus.CREATED.value())
        .body("success", equalTo(true))
        .body("data.url", equalTo("https://example.com/webhooks/realillust"))
        .body("data.enabled", equalTo(true))
        .body("data.hasSecret", equalTo(true))
        .extract()
        .path<String>("data.id")

    protected fun 웹훅_엔드포인트_목록에서_등록된_엔드포인트를_확인한다(accessToken: String, organizationPublicId: String, webhookId: String) {
        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessToken)
            .get("/v1/organizations/$organizationPublicId/webhooks")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("success", equalTo(true))
            .body("data", hasSize<Int>(1))
            .body("data[0].id", equalTo(webhookId))
            .body("data[0].enabled", equalTo(true))
    }

    protected fun 현재_사용량을_조회해서_확인한다(
        accessToken: String,
        organizationPublicId: String,
        usedCount: Int,
        reservedCount: Int,
    ) {
        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessToken)
            .get("/v1/organizations/$organizationPublicId/usage/current")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("success", equalTo(true))
            .body("data.limitCount", equalTo(100))
            .body("data.usedCount", equalTo(usedCount))
            .body("data.reservedCount", equalTo(reservedCount))
            .body("data.remainingCount", equalTo(100 - usedCount - reservedCount))
    }

    protected fun 분석을_접수한다(
        secretKey: String,
        payload: String = """{"input":{"kind":"untyped","value":"sample"}}""",
        idempotencyKey: String? = null,
    ): String = 분석_접수_요청을_보낸다(secretKey, payload, idempotencyKey)
        .then()
        .statusCode(HttpStatus.ACCEPTED.value())
        .body("success", equalTo(true))
        .body("data.analysisId", notNullValue())
        .body("data.status", equalTo("RECEIVED"))
        .extract()
        .path<String>("data.analysisId")

    protected fun 분석_접수_요청을_보낸다(secretKey: String, payload: String, idempotencyKey: String? = null): Response =
        RestAssured.given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer $secretKey")
            .apply {
                if (idempotencyKey != null) {
                    header("Idempotency-Key", idempotencyKey)
                }
            }
            .body(payload)
            .post("/v1/analyses")

    protected fun 분석_상세에서_상태를_확인한다(secretKey: String, analysisId: String, status: AnalysisStatus) {
        RestAssured.given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer $secretKey")
            .get("/v1/analyses/$analysisId")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("success", equalTo(true))
            .body("data.analysisId", equalTo(analysisId))
            .body("data.status", equalTo(status.name))
    }

    protected fun 조직_분석_목록에서_분석을_확인한다(
        accessToken: String,
        organizationPublicId: String,
        analysisId: String,
        status: AnalysisStatus,
    ) {
        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessToken)
            .get("/v1/organizations/$organizationPublicId/analyses")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("success", equalTo(true))
            .body("data.items", hasSize<Int>(greaterThanOrEqualTo(1)))
            .body("data.items[0].analysisId", equalTo(analysisId))
            .body("data.items[0].status", equalTo(status.name))
    }

    protected fun 웹훅_delivery_목록에서_상태를_확인한다(
        accessToken: String,
        organizationPublicId: String,
        status: WebhookDeliveryStatus,
    ): String = RestAssured.given()
        .cookie(authProperties.accessToken.cookie.name, accessToken)
        .get("/v1/organizations/$organizationPublicId/webhook-deliveries")
        .then()
        .statusCode(HttpStatus.OK.value())
        .body("success", equalTo(true))
        .body("data.items", hasSize<Int>(greaterThanOrEqualTo(1)))
        .body("data.items[0].status", equalTo(status.name))
        .extract()
        .path<String>("data.items[0].deliveryId")

    protected fun 웹훅_attempt_목록에서_시도를_확인한다(
        accessToken: String,
        organizationPublicId: String,
        deliveryId: String,
        responseStatus: Int,
    ) {
        RestAssured.given()
            .cookie(authProperties.accessToken.cookie.name, accessToken)
            .get("/v1/organizations/$organizationPublicId/webhook-deliveries/$deliveryId/attempts")
            .then()
            .statusCode(HttpStatus.OK.value())
            .body("success", equalTo(true))
            .body("data.items", hasSize<Int>(1))
            .body("data.items[0].attemptNumber", equalTo(1))
            .body("data.items[0].responseStatus", equalTo(responseStatus))
    }

    protected fun findSavedAnalysis(analysisId: String): Analysis =
        requireNotNull(analysisRepository.findByPublicId(UUID.fromString(analysisId)))

    protected fun findCurrentUsagePeriod(organizationId: Long): UsagePeriod = requireNotNull(
        usagePeriodRepository.findByOrganizationIdAndPeriod(
            organizationId = organizationId,
            periodStart = currentPeriodStart(),
            periodEnd = currentPeriodEnd(),
        ),
    )

    protected fun assertUsageReservationStatus(analysis: Analysis, status: String) {
        val reservation = requireNotNull(analysisUsageReservationJpaRepository.findByAnalysisId(analysis.id))
        assertThat(reservation.status.name).isEqualTo(status)
    }

    protected fun assertAnalysisJobCreated(analysis: Analysis) {
        val jobs = analysisJobJpaRepository.findAll().filter { it.analysisId == analysis.id }
        assertThat(jobs).hasSize(1)
    }

    protected fun assertWebhookDeliveryCreated(analysis: Analysis) {
        val deliveries = webhookDeliveryJpaRepository.findAll().filter { it.analysisId == analysis.id }
        assertThat(deliveries).hasSize(1)
    }

    protected fun findSavedWebhookDelivery(analysis: Analysis): WebhookDelivery =
        requireNotNull(webhookDeliveryJpaRepository.findAll().singleOrNull { it.analysisId == analysis.id })

    protected fun findSavedIdempotencyKey(
        organizationId: Long,
        apiKeyId: Long,
        idempotencyKey: String,
    ): IdempotencyKey? = idempotencyKeyRepository.findByScopedKey(
        organizationId = organizationId,
        apiKeyId = apiKeyId,
        idempotencyKey = idempotencyKey,
    )

    protected fun markUsageReservationExpired(analysis: Analysis) {
        jdbcTemplate.update(
            "UPDATE analysis_usage_reservations SET expires_at = ? WHERE analysis_id = ?",
            Timestamp.from(Instant.now(clock).minusSeconds(1)),
            analysis.id,
        )
    }

    protected fun setCurrentUsagePeriodCounts(
        organizationId: Long,
        usedCount: Int,
        reservedCount: Int,
        limitCount: Int = 100,
    ): UsagePeriod {
        val usagePeriod = findCurrentUsagePeriodOrCreate(organizationId, limitCount)
        usagePeriod.usedCount = usedCount
        usagePeriod.reservedCount = reservedCount
        return usagePeriodRepository.save(usagePeriod)
    }

    private fun findCurrentUsagePeriodOrCreate(organizationId: Long, limitCount: Int): UsagePeriod =
        usagePeriodRepository.findByOrganizationIdAndPeriod(
            organizationId = organizationId,
            periodStart = currentPeriodStart(),
            periodEnd = currentPeriodEnd(),
        ) ?: usagePeriodRepository.save(
            UsagePeriod(
                organizationId = organizationId,
                periodStart = currentPeriodStart(),
                periodEnd = currentPeriodEnd(),
                limitCount = limitCount,
            ),
        )

    protected fun currentPeriodStart(): Instant = YearMonth.now(clock).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC)

    protected fun currentPeriodEnd(): Instant =
        YearMonth.now(clock).plusMonths(1).atDay(1).atStartOfDay().toInstant(ZoneOffset.UTC)

    private fun saveOnboardingProfile(user: User) {
        onboardingProfileRepository.save(
            OnboardingProfile(
                userId = user.id,
                acquisitionSource = "검색",
                userType = "개발자",
                primaryUseCase = "API 연동",
                completedAt = Instant.now(clock),
            ),
        )
    }

    private fun createOrganization(user: User, publicId: String): Organization {
        val organization = organizationRepository.save(
            Organization(publicId = publicId, name = "$publicId organization"),
        )
        organizationMemberRepository.save(
            OrganizationMember(
                organizationId = organization.id,
                userId = user.id,
                role = OrganizationRole.OWNER,
            ),
        )
        organizationEntitlementRepository.save(
            OrganizationEntitlement(organizationId = organization.id, planCode = PlanCode.FREE),
        )
        return organization
    }
}
