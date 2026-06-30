package com.realillust.inspection.infra.persistence

import com.realillust.apikey.application.ApiKeyRepository
import com.realillust.apikey.application.ApiKeyService
import com.realillust.inspection.application.InspectionRepository
import com.realillust.inspection.domain.Inspection
import com.realillust.inspection.domain.InspectionSource
import com.realillust.inspection.domain.InspectionStatus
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

class InspectionRepositoryTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val apiKeyService: ApiKeyService,
    private val inspectionRepository: InspectionRepository,
    private val objectMapper: ObjectMapper,
) : AbstractIntegrationTest() {

    @Test
    fun `inspection receipt를 저장하고 public id로 조회한다`() {
        val owner = createUser("inspection-repo@example.com")
        val organization = createOrganization(owner, "org_inspectionrepo")
        val createdKey = apiKeyService.create(owner.id, organization.publicId, "Inspection key")
        val apiKey = requireNotNull(apiKeyRepository.findByKeyId(createdKey.id))
        val payload = objectMapper.readTree("""{"probe":"value"}""")

        val saved = inspectionRepository.save(
            Inspection(
                publicId = "insp_repository_test",
                organizationId = organization.id,
                apiKeyId = apiKey.id,
                source = InspectionSource.API,
                status = InspectionStatus.RECEIVED,
                requestPayload = payload,
            ),
        )

        val found = inspectionRepository.findByPublicId(saved.publicId)

        assertThat(found).isNotNull
        assertThat(found?.publicId).isEqualTo("insp_repository_test")
        assertThat(found?.organizationId).isEqualTo(organization.id)
        assertThat(found?.apiKeyId).isEqualTo(apiKey.id)
        assertThat(found?.source).isEqualTo(InspectionSource.API)
        assertThat(found?.status).isEqualTo(InspectionStatus.RECEIVED)
        assertThat(found?.requestPayload?.get("probe")?.asString()).isEqualTo("value")
    }

    private fun createUser(email: String): User = userRepository.save(
        User(name = "Inspection Repo User", email = email, emailVerified = true, image = null),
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
