package com.realillust.organization.application

import com.realillust.organization.domain.OrganizationRole
import com.realillust.organization.domain.PlanCode
import com.realillust.support.AbstractIntegrationTest
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class CreateDefaultOrganizationServiceTest(
    private val userRepository: UserRepository,
    private val createDefaultOrganizationService: CreateDefaultOrganizationService,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
) : AbstractIntegrationTest() {

    @Test
    fun `기본 조직과 소유자 멤버십 및 무료 사용 권한을 생성한다`() {
        val user = userRepository.save(
            User(
                name = "Signup User",
                email = "signup-user@example.com",
                emailVerified = true,
                image = null,
            ),
        )

        val organization = createDefaultOrganizationService(
            userId = user.id,
            userName = user.name,
        )

        val memberships = organizationMemberRepository.findAllByUserId(user.id)
        val entitlement = organizationEntitlementRepository.findByOrganizationId(organization.id)

        assertThat(organization.name).isEqualTo("Signup User's personal organization")
        assertThat(organization.publicId).startsWith("org_")
        assertThat(organization.publicId).hasSize(14)
        assertThat(memberships).hasSize(1)
        assertThat(memberships.single().organizationId).isEqualTo(organization.id)
        assertThat(memberships.single().role).isEqualTo(OrganizationRole.OWNER)
        assertThat(entitlement).isNotNull
        assertThat(entitlement?.planCode).isEqualTo(PlanCode.FREE)
    }
}
