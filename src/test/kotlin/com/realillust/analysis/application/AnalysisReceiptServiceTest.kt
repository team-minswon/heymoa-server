package com.realillust.analysis.application

import com.realillust.analysis.application.dto.CreateAnalysisReceiptCommand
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
