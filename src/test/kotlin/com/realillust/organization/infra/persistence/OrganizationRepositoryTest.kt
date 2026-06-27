package com.realillust.organization.infra.persistence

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

class OrganizationRepositoryTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
) : AbstractIntegrationTest() {

    @Test
    fun `조직 멤버와 entitlement를 저장하고 조회한다`() {
        val user = userRepository.save(
            User(
                name = "Kim",
                email = "kim-org-repository@example.com",
                emailVerified = true,
                image = null,
            ),
        )
        val organization = organizationRepository.save(
            Organization(
                publicId = "org_test123",
                name = "Kim's personal organization",
            ),
        )

        organizationMemberRepository.save(
            OrganizationMember(
                organizationId = organization.id,
                userId = user.id,
                role = OrganizationRole.OWNER,
            ),
        )
        organizationEntitlementRepository.save(
            OrganizationEntitlement(
                organizationId = organization.id,
                planCode = PlanCode.FREE,
            ),
        )

        val memberships = organizationMemberRepository.findAllByUserId(user.id)
        val entitlement = organizationEntitlementRepository.findByOrganizationId(organization.id)

        assertThat(organizationRepository.count()).isEqualTo(1)
        val found = organizationRepository.findById(organization.id)
        assertThat(found).isNotNull
        assertThat(found?.publicId).isEqualTo("org_test123")
        assertThat(found?.name).isEqualTo("Kim's personal organization")
        assertThat(memberships).hasSize(1)
        assertThat(memberships.single().organizationId).isEqualTo(organization.id)
        assertThat(memberships.single().role).isEqualTo(OrganizationRole.OWNER)
        assertThat(entitlement).isNotNull
        assertThat(entitlement?.planCode).isEqualTo(PlanCode.FREE)
    }
}
