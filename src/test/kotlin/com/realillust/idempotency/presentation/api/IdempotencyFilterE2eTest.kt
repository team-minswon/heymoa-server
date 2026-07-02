package com.realillust.idempotency.presentation.api

import com.realillust.analysis.application.AnalysisRepository
import com.realillust.apikey.application.ApiKeyRepository
import com.realillust.apikey.application.CreateApiKeyService
import com.realillust.idempotency.application.IdempotencyFingerprint
import com.realillust.idempotency.application.IdempotencyKeyRepository
import com.realillust.idempotency.domain.IdempotencyKey
import com.realillust.idempotency.domain.IdempotencyKeyStatus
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
import io.restassured.response.Response
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import java.time.Duration
import java.time.Instant
import java.util.*

class IdempotencyFilterE2eTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val createApiKeyService: CreateApiKeyService,
    private val idempotencyKeyRepository: IdempotencyKeyRepository,
    private val analysisRepository: AnalysisRepository,
) : AbstractE2eTest() {

    private lateinit var secretKey: String
    private lateinit var organization: Organization
    private var apiKeyId: Long = 0L

    @BeforeEach
    fun setUpFixture() {
        val owner = createUser("common-idempotency@example.com")
        organization = createOrganization(owner, "org_common_idempotency_e2e")
        val createdKey = createApiKeyService(owner.id, organization.publicId, "test-key")
        val apiKey = requireNotNull(apiKeyRepository.findByKeyId(createdKey.id))
        secretKey = createdKey.secretKey
        apiKeyId = apiKey.id
    }

    @Test
    fun `멱등성 키가 없으면 요청마다 새 분석을 생성한다`() {
        val payload = """{"input":{"kind":"no_key"}}"""

        val firstId = postAnalysis(payload = payload, idempotencyKey = null)
            .then()
            .statusCode(HttpStatus.ACCEPTED.value())
            .extract()
            .path<String>("data.analysisId")
        val secondId = postAnalysis(payload = payload, idempotencyKey = null)
            .then()
            .statusCode(HttpStatus.ACCEPTED.value())
            .extract()
            .path<String>("data.analysisId")

        assertThat(firstId).isNotEqualTo(secondId)
    }

    @Test
    fun `같은 키와 같은 본문이면 부수효과를 중복 생성하지 않고 저장된 응답을 재생한다`() {
        val payload = """{"input":{"kind":"replay"}}"""
        val key = "idem-replay-key"

        val firstId = postAnalysis(payload = payload, idempotencyKey = key)
            .then()
            .statusCode(HttpStatus.ACCEPTED.value())
            .body("success", equalTo(true))
            .extract()
            .path<String>("data.analysisId")

        val secondId = postAnalysis(payload = payload, idempotencyKey = key)
            .then()
            .statusCode(HttpStatus.ACCEPTED.value())
            .body("success", equalTo(true))
            .body("data.analysisId", equalTo(firstId))
            .extract()
            .path<String>("data.analysisId")

        assertThat(secondId).isEqualTo(firstId)
        assertThat(analysisRepository.findByPublicId(UUID.fromString(firstId))).isNotNull
        assertThat(
            idempotencyKeyRepository.findByScopedKey(
                organizationId = organization.id,
                apiKeyId = apiKeyId,
                idempotencyKey = key,
            ),
        ).isNotNull
    }

    @Test
    fun `같은 키와 다른 본문이면 충돌을 반환한다`() {
        val key = "idem-conflict-key"

        postAnalysis(payload = """{"input":{"kind":"first"}}""", idempotencyKey = key)
            .then()
            .statusCode(HttpStatus.ACCEPTED.value())

        postAnalysis(payload = """{"input":{"kind":"second"}}""", idempotencyKey = key)
            .then()
            .statusCode(HttpStatus.CONFLICT.value())
            .body("success", equalTo(false))
            .body("error.code", equalTo("IDEMPOTENCY_CONFLICT"))
    }

    @Test
    fun `처리 중인 같은 키는 진행 중 응답을 반환한다`() {
        val payload = """{"input":{"kind":"processing"}}"""
        val key = "idem-processing-key"
        val now = Instant.now()
        idempotencyKeyRepository.save(
            IdempotencyKey(
                organizationId = organization.id,
                apiKeyId = apiKeyId,
                idempotencyKey = key,
                requestFingerprint = IdempotencyFingerprint.create(
                    method = "POST",
                    operationId = "analysis.create",
                    body = payload.toByteArray(),
                ),
                status = IdempotencyKeyStatus.PROCESSING,
                lockedUntil = now.plus(Duration.ofMinutes(5)),
                expiresAt = now.plus(Duration.ofHours(24)),
            ),
        )

        postAnalysis(payload = payload, idempotencyKey = key)
            .then()
            .statusCode(HttpStatus.CONFLICT.value())
            .body("error.code", equalTo("IDEMPOTENCY_IN_PROGRESS"))
    }

    @Test
    fun `잘못된 키 길이는 행을 저장하지 않고 잘못된 요청을 반환한다`() {
        val key = "x".repeat(256)

        postAnalysis(payload = """{"input":{"kind":"invalid_key"}}""", idempotencyKey = key)
            .then()
            .statusCode(HttpStatus.BAD_REQUEST.value())
            .body("error.code", equalTo("IDEMPOTENCY_INVALID_KEY"))
    }

    @Test
    fun `인증 실패는 멱등성 행을 생성하지 않는다`() {
        RestAssured.given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer invalid")
            .header("Idempotency-Key", "auth-failure-key")
            .body("""{"input":{"kind":"auth_failure"}}""")
            .post("/v1/analyses")
            .then()
            .statusCode(HttpStatus.UNAUTHORIZED.value())

        val stored = idempotencyKeyRepository.findByScopedKey(
            organizationId = organization.id,
            apiKeyId = apiKeyId,
            idempotencyKey = "auth-failure-key",
        )
        assertThat(stored).isNull()
    }

    private fun postAnalysis(payload: String, idempotencyKey: String?): Response = RestAssured.given()
        .header(HttpHeaders.AUTHORIZATION, "Bearer $secretKey")
        .apply {
            if (idempotencyKey != null) {
                header("Idempotency-Key", idempotencyKey)
            }
        }
        .body(payload)
        .post("/v1/analyses")

    private fun createUser(email: String): User = userRepository.save(
        User(name = "Idempotency E2E User", email = email, emailVerified = true, image = null),
    )

    private fun createOrganization(user: User, publicId: String): Organization {
        val org = organizationRepository.save(Organization(publicId = publicId, name = "$publicId organization"))
        organizationMemberRepository.save(
            OrganizationMember(organizationId = org.id, userId = user.id, role = OrganizationRole.OWNER),
        )
        organizationEntitlementRepository.save(
            OrganizationEntitlement(organizationId = org.id, planCode = PlanCode.FREE),
        )
        return org
    }
}
