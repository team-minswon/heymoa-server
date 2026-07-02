package com.realillust.analysis.infra.persistence

import com.fasterxml.jackson.databind.ObjectMapper
import com.realillust.analysis.application.AnalysisRepository
import com.realillust.analysis.domain.Analysis
import com.realillust.analysis.domain.AnalysisSource
import com.realillust.analysis.domain.AnalysisStatus
import com.realillust.apikey.application.ApiKeyRepository
import com.realillust.apikey.application.CreateApiKeyService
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
import java.util.*

class AnalysisRepositoryTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val createApiKeyService: CreateApiKeyService,
    private val analysisRepository: AnalysisRepository,
    private val objectMapper: ObjectMapper,
) : AbstractIntegrationTest() {

    @Test
    fun `분석 접수 기록을 저장하고 public id로 조회한다`() {
        val owner = createUser("analysis-repo@example.com")
        val organization = createOrganization(owner, "org_analysisrepo")
        val createdKey = createApiKeyService(owner.id, organization.publicId, "Analysis key")
        val apiKey = requireNotNull(apiKeyRepository.findByKeyId(createdKey.id))
        val payload = objectMapper.readTree("""{"probe":"value"}""")

        val saved = analysisRepository.save(
            Analysis(
                publicId = UUID.randomUUID(),
                organizationId = organization.id,
                apiKeyId = apiKey.id,
                source = AnalysisSource.API,
                status = AnalysisStatus.RECEIVED,
                requestPayload = payload,
            ),
        )

        val found = analysisRepository.findByPublicId(saved.publicId)

        assertThat(found).isNotNull
        assertThat(found?.publicId).isEqualTo(saved.publicId)
        assertThat(found?.organizationId).isEqualTo(organization.id)
        assertThat(found?.apiKeyId).isEqualTo(apiKey.id)
        assertThat(found?.source).isEqualTo(AnalysisSource.API)
        assertThat(found?.status).isEqualTo(AnalysisStatus.RECEIVED)
        assertThat(found?.requestPayload?.get("probe")?.asText()).isEqualTo("value")
    }

    private fun createUser(email: String): User = userRepository.save(
        User(name = "Analysis Repo User", email = email, emailVerified = true, image = null),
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
