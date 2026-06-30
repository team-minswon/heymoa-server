package com.realillust.inspection.application

import com.realillust.apikey.application.ApiKeyRepository
import com.realillust.apikey.application.ApiKeyService
import com.realillust.inspection.application.dto.CreateInspectionReceiptCommand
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

class InspectionReceiptServiceTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val apiKeyRepository: ApiKeyRepository,
    private val apiKeyService: ApiKeyService,
    private val inspectionRepository: InspectionRepository,
    private val inspectionReceiptService: InspectionReceiptService,
    private val objectMapper: ObjectMapper,
) : AbstractIntegrationTest() {

    @Test
    fun `API key context와 JSON payload로 inspection receipt를 생성한다`() {
        val owner = createUser("inspection-service@example.com")
        val organization = createOrganization(owner, "org_inspectionservice")
        val createdKey = apiKeyService.create(owner.id, organization.publicId, "Inspection key")
        val apiKey = requireNotNull(apiKeyRepository.findByKeyId(createdKey.id))
        val payload = objectMapper.readTree("""{"input":{"kind":"untyped"}}""")

        val result = inspectionReceiptService.create(
            CreateInspectionReceiptCommand(
                organizationId = organization.id,
                apiKeyId = apiKey.id,
                requestPayload = payload,
            ),
        )

        val saved = inspectionRepository.findByPublicId(result.inspectionId)
        assertThat(result.inspectionId).startsWith("insp_")
        assertThat(result.status).isEqualTo("RECEIVED")
        assertThat(saved).isNotNull
        assertThat(saved?.organizationId).isEqualTo(organization.id)
        assertThat(saved?.apiKeyId).isEqualTo(apiKey.id)
        assertThat(saved?.status).isEqualTo(InspectionStatus.RECEIVED)
        assertThat(saved?.requestPayload?.get("input")?.get("kind")?.asString()).isEqualTo("untyped")
    }

    private fun createUser(email: String): User = userRepository.save(
        User(name = "Inspection Service User", email = email, emailVerified = true, image = null),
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
