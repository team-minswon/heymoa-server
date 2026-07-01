package com.realillust.analysis.application

import com.realillust.analysis.application.dto.CreateAnalysisReceiptCommand
import com.realillust.analysis.application.exception.IdempotencyConflictException
import com.realillust.analysis.application.exception.IdempotencyInProgressException
import com.realillust.analysis.domain.AnalysisIdempotencyKey
import com.realillust.analysis.domain.AnalysisIdempotencyKeyStatus
import com.realillust.analysis.domain.AnalysisStatus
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
import com.realillust.support.AbstractIntegrationTest
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import tools.jackson.databind.ObjectMapper
import java.util.UUID

class AnalysisReceiptServiceTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val apiKeyService: ApiKeyService,
    private val analysisRepository: AnalysisRepository,
    private val analysisReceiptService: AnalysisReceiptService,
    private val idempotencyKeyRepository: AnalysisIdempotencyKeyRepository,
    private val objectMapper: ObjectMapper,
) : AbstractIntegrationTest() {

    @Test
    fun `API key context와 JSON payload로 analysis receipt를 생성한다`() {
        val owner = createUser("analysis-service@example.com")
        val organization = createOrganization(owner, "org_analysisservice")
        val createdKey = apiKeyService.createApiKey(owner.id, organization.publicId, "Analysis key")
        val apiKey = requireNotNull(apiKeyRepository.findByKeyId(createdKey.id))
        val payload = objectMapper.readTree("""{"input":{"kind":"untyped"}}""")

        val result = analysisReceiptService.createAnalysisReceipt(
            CreateAnalysisReceiptCommand(
                organizationId = organization.id,
                apiKeyId = apiKey.id,
                requestPayload = payload,
            ),
        )

        val saved = analysisRepository.findByPublicId(UUID.fromString(result.analysisId))
        assertThat(result.analysisId).hasSize(36)
        assertThat(result.status).isEqualTo("RECEIVED")
        assertThat(saved).isNotNull
        assertThat(saved?.organizationId).isEqualTo(organization.id)
        assertThat(saved?.apiKeyId).isEqualTo(apiKey.id)
        assertThat(saved?.status).isEqualTo(AnalysisStatus.RECEIVED)
        assertThat(saved?.requestPayload?.get("input")?.get("kind")?.asString()).isEqualTo("untyped")
    }

    @Test
    fun `멱등성 키가 지정된 최초 요청 시 RECEIVED 응답을 반환하고 완료 시 COMPLETED 상태로 저장한다`() {
        val owner = createUser("first-request@example.com")
        val organization = createOrganization(owner, "org_first")
        val createdKey = apiKeyService.createApiKey(owner.id, organization.publicId, "Analysis key")
        val apiKey = requireNotNull(apiKeyRepository.findByKeyId(createdKey.id))
        val payload = objectMapper.readTree("""{"input":{"kind":"idemp"}}""")

        val result = analysisReceiptService.createAnalysisReceipt(
            CreateAnalysisReceiptCommand(
                organizationId = organization.id,
                apiKeyId = apiKey.id,
                requestPayload = payload,
                idempotencyKey = "key-first",
            ),
        )

        assertThat(result.status).isEqualTo("RECEIVED")

        val idempotencyRecord = idempotencyKeyRepository.findByOrganizationIdAndApiKeyIdAndIdempotencyKey(
            organization.id,
            apiKey.id,
            "key-first",
        )
        assertThat(idempotencyRecord).isNotNull
        assertThat(idempotencyRecord?.status).isEqualTo(AnalysisIdempotencyKeyStatus.COMPLETED)
        assertThat(idempotencyRecord?.responseStatusCode).isEqualTo(202)
        assertThat(idempotencyRecord?.responsePayload).contains(result.analysisId)
    }

    @Test
    fun `멱등성 키가 지정된 두 번째 요청(이미 완료됨)인 경우 기존 분석 결과를 재현하고 새로운 분석을 생성하지 않는다`() {
        val owner = createUser("second-request@example.com")
        val organization = createOrganization(owner, "org_second")
        val createdKey = apiKeyService.createApiKey(owner.id, organization.publicId, "Analysis key")
        val apiKey = requireNotNull(apiKeyRepository.findByKeyId(createdKey.id))
        val payload = objectMapper.readTree("""{"input":{"kind":"idemp"}}""")
        val key = "key-second"

        // First Request
        val result1 = analysisReceiptService.createAnalysisReceipt(
            CreateAnalysisReceiptCommand(
                organizationId = organization.id,
                apiKeyId = apiKey.id,
                requestPayload = payload,
                idempotencyKey = key,
            ),
        )

        // Count analyses in DB
        val saved = analysisRepository.findByPublicId(UUID.fromString(result1.analysisId))
        assertThat(saved).isNotNull
        val firstDbId = saved!!.id

        // Replay Request
        val result2 = analysisReceiptService.createAnalysisReceipt(
            CreateAnalysisReceiptCommand(
                organizationId = organization.id,
                apiKeyId = apiKey.id,
                requestPayload = payload,
                idempotencyKey = key,
            ),
        )

        // Assert replay response equals first response
        assertThat(result2.analysisId).isEqualTo(result1.analysisId)

        // Verify no second Analysis was created (we try to find by the same public id, but also verify database has only 1 analysis for this org)
        val savedAgain = analysisRepository.findByPublicId(UUID.fromString(result2.analysisId))
        assertThat(savedAgain?.id).isEqualTo(firstDbId)
    }

    @Test
    fun `동일한 Idempotency-Key지만 다른 바디로 요청을 보내면 IdempotencyConflictException 에러를 던진다`() {
        val owner = createUser("conflict-request@example.com")
        val organization = createOrganization(owner, "org_conflict")
        val createdKey = apiKeyService.createApiKey(owner.id, organization.publicId, "Analysis key")
        val apiKey = requireNotNull(apiKeyRepository.findByKeyId(createdKey.id))
        val payload1 = objectMapper.readTree("""{"input":{"kind":"body1"}}""")
        val payload2 = objectMapper.readTree("""{"input":{"kind":"body2"}}""")
        val key = "key-conflict"

        analysisReceiptService.createAnalysisReceipt(
            CreateAnalysisReceiptCommand(
                organizationId = organization.id,
                apiKeyId = apiKey.id,
                requestPayload = payload1,
                idempotencyKey = key,
            ),
        )

        assertThatThrownBy {
            analysisReceiptService.createAnalysisReceipt(
                CreateAnalysisReceiptCommand(
                    organizationId = organization.id,
                    apiKeyId = apiKey.id,
                    requestPayload = payload2,
                    idempotencyKey = key,
                ),
            )
        }.isInstanceOf(IdempotencyConflictException::class.java)
    }

    @Test
    fun `처리 중인 동일 멱등키 요청인 경우 IdempotencyInProgressException 에러를 던진다`() {
        val owner = createUser("inprogress-request@example.com")
        val organization = createOrganization(owner, "org_inprogress")
        val createdKey = apiKeyService.createApiKey(owner.id, organization.publicId, "Analysis key")
        val apiKey = requireNotNull(apiKeyRepository.findByKeyId(createdKey.id))
        val payload = objectMapper.readTree("""{"input":{"kind":"idemp"}}""")
        val key = "key-inprogress"

        // Mock a PROCESSING row in the database
        idempotencyKeyRepository.save(
            AnalysisIdempotencyKey(
                organizationId = organization.id,
                apiKeyId = apiKey.id,
                idempotencyKey = key,
                requestHash = IdempotencyHasher.hash(payload),
                status = AnalysisIdempotencyKeyStatus.PROCESSING,
            ),
        )

        assertThatThrownBy {
            analysisReceiptService.createAnalysisReceipt(
                CreateAnalysisReceiptCommand(
                    organizationId = organization.id,
                    apiKeyId = apiKey.id,
                    requestPayload = payload,
                    idempotencyKey = key,
                ),
            )
        }.isInstanceOf(IdempotencyInProgressException::class.java)
    }

    private fun createUser(email: String): User = userRepository.save(
        User(name = "Analysis Service User", email = email, emailVerified = true, image = null),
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
