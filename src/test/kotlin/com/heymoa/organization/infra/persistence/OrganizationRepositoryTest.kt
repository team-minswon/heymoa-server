package com.heymoa.organization.infra.persistence

import com.heymoa.organization.application.OrganizationEntitlementRepository
import com.heymoa.organization.application.OrganizationMemberRepository
import com.heymoa.organization.application.OrganizationRepository
import com.heymoa.organization.domain.Organization
import com.heymoa.organization.domain.OrganizationEntitlement
import com.heymoa.organization.domain.OrganizationMember
import com.heymoa.organization.domain.OrganizationRole
import com.heymoa.organization.domain.PlanCode
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class OrganizationRepositoryTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
) : AbstractIntegrationTest() {

    @Test
    fun `조직 멤버와 사용 권한을 저장하고 조회한다`() {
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
