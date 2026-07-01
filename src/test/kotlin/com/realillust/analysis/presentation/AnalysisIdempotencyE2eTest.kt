package com.realillust.analysis.presentation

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
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors

class AnalysisIdempotencyE2eTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val apiKeyService: ApiKeyService,
) : AbstractE2eTest() {

    private lateinit var secretKey: String

    @BeforeEach
    fun setUp() {
        val owner = createUser("controller-idemp@example.com")
        val org = createOrganization(owner, "org_controller_idemp")
        val createdKey = apiKeyService.createApiKey(owner.id, org.publicId, "test-key")
        secretKey = createdKey.secretKey
    }

    @Test
    fun `동일한 Idempotency-Key와 동일한 바디로 요청을 연속해서 보내면 저장된 동일한 응답을 반환한다`() {
        val payload = """{"input":{"kind":"idempotency_test"}}"""
        val key = "idem-key-999"

        // 1. First Request
        val firstId = RestAssured.given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer $secretKey")
            .header("Idempotency-Key", key)
            .body(payload)
            .post("/v1/analyses")
            .then()
            .statusCode(HttpStatus.ACCEPTED.value())
            .body("success", equalTo(true))
            .extract()
            .path<String>("data.analysisId")

        // 2. Replay Request
        RestAssured.given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer $secretKey")
            .header("Idempotency-Key", key)
            .body(payload)
            .post("/v1/analyses")
            .then()
            .statusCode(HttpStatus.ACCEPTED.value())
            .body("success", equalTo(true))
            .body("data.analysisId", equalTo(firstId))
    }

    @Test
    fun `동일한 Idempotency-Key지만 다른 바디로 요청을 보내면 409 IDEMPOTENCY_CONFLICT 에러를 반환한다`() {
        val payload1 = """{"input":{"kind":"body1"}}"""
        val payload2 = """{"input":{"kind":"body2"}}"""
        val key = "idem-key-888"

        RestAssured.given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer $secretKey")
            .header("Idempotency-Key", key)
            .body(payload1)
            .post("/v1/analyses")
            .then()
            .statusCode(HttpStatus.ACCEPTED.value())

        RestAssured.given()
            .header(HttpHeaders.AUTHORIZATION, "Bearer $secretKey")
            .header("Idempotency-Key", key)
            .body(payload2)
            .post("/v1/analyses")
            .then()
            .statusCode(HttpStatus.CONFLICT.value())
            .body("success", equalTo(false))
            .body("error.code", equalTo("IDEMPOTENCY_CONFLICT"))
    }

    @Test
    fun `동시에 동일한 멱등키로 여러 요청이 유입되면 한 개만 수락되고 나머지는 409 IDEMPOTENCY_IN_PROGRESS를 반환한다`() {
        val payload = """{"input":{"kind":"concurrent"}}"""
        val key = "idem-key-concurrent"
        val executor = Executors.newFixedThreadPool(4)

        val futures = (1..4).map {
            CompletableFuture.supplyAsync({
                RestAssured.given()
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $secretKey")
                    .header("Idempotency-Key", key)
                    .body(payload)
                    .post("/v1/analyses")
            }, executor)
        }

        CompletableFuture.allOf(*futures.toTypedArray()).join()
        val responses = futures.map { it.get() }

        val succeeded = responses.count { it.statusCode == HttpStatus.ACCEPTED.value() }
        val rejected = responses.count { it.statusCode == HttpStatus.CONFLICT.value() }

        assertThat(succeeded).isEqualTo(1)
        assertThat(rejected).isEqualTo(3)

        responses.filter { it.statusCode == HttpStatus.CONFLICT.value() }.forEach {
            it.then().body("error.code", equalTo("IDEMPOTENCY_IN_PROGRESS"))
        }
        executor.shutdown()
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
}
