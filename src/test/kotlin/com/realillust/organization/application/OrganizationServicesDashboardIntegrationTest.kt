package com.realillust.organization.application

import com.realillust.organization.application.exception.OrganizationForbiddenException
import com.realillust.organization.application.exception.OrganizationNotFoundException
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

class OrganizationServicesDashboardIntegrationTest(
    private val userRepository: UserRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
    private val getOrganizationsForUserService: GetOrganizationsForUserService,
    private val getOrganizationDetailService: GetOrganizationDetailService,
    private val getOrganizationMembersService: GetOrganizationMembersService,
    private val updateOrganizationNameService: UpdateOrganizationNameService,
) : AbstractIntegrationTest() {

    @Test
    fun `내 조직 목록을 조회한다`() {
        val user = createUser("owner-list@example.com")
        createOrganizationFixture(user, "org_first111", "First organization")
        createOrganizationFixture(user, "org_second22", "Second organization")

        val organizations = getOrganizationsForUserService(user.id)

        assertThat(organizations).hasSize(2)
        assertThat(organizations.first().publicId).isEqualTo("org_first111")
        assertThat(organizations.first().role).isEqualTo(OrganizationRole.OWNER)
        assertThat(organizations.first().planCode).isEqualTo(PlanCode.FREE)
    }

    @Test
    fun `멤버는 조직 상세를 조회한다`() {
        val user = createUser("owner-detail@example.com")
        createOrganizationFixture(user, "org_detail11", "Detail organization")

        val organization = getOrganizationDetailService(user.id, "org_detail11")

        assertThat(organization.publicId).isEqualTo("org_detail11")
        assertThat(organization.name).isEqualTo("Detail organization")
        assertThat(organization.role).isEqualTo(OrganizationRole.OWNER)
        assertThat(organization.planCode).isEqualTo(PlanCode.FREE)
        assertThat(organization.memberCount).isEqualTo(1L)
    }

    @Test
    fun `멤버가 아니면 조직 상세 조회에서 찾을 수 없음으로 처리한다`() {
        val owner = createUser("owner-hidden@example.com")
        val otherUser = createUser("other-hidden@example.com")
        createOrganizationFixture(owner, "org_hidden11", "Hidden organization")

        assertThatThrownBy {
            getOrganizationDetailService(otherUser.id, "org_hidden11")
        }.isInstanceOf(OrganizationNotFoundException::class.java)
    }

    @Test
    fun `조직 멤버 목록을 조회한다`() {
        val owner = createUser("owner-members@example.com", "멤버장")
        createOrganizationFixture(owner, "org_members1", "Members organization")

        val members = getOrganizationMembersService(owner.id, "org_members1")

        assertThat(members).hasSize(1)
        val member = members.single()
        assertThat(member.userId).isEqualTo(owner.id)
        assertThat(member.name).isEqualTo("멤버장")
        assertThat(member.email).isEqualTo("owner-members@example.com")
        assertThat(member.image).isEqualTo("https://example.com/owner-members@example.com.png")
        assertThat(member.role).isEqualTo(OrganizationRole.OWNER)
        assertThat(member.joinedAt).isNotNull
    }

    @Test
    fun `소유자는 조직 이름을 수정한다`() {
        val owner = createUser("owner-rename@example.com")
        createOrganizationFixture(owner, "org_rename11", "Old organization")

        val organization = updateOrganizationNameService(
            owner.id,
            "org_rename11",
            "Realillust API Lab",
        )

        assertThat(organization.publicId).isEqualTo("org_rename11")
        assertThat(organization.name).isEqualTo("Realillust API Lab")
    }

    @Test
    fun `소유자가 아니면 조직 이름 수정이 거부된다`() {
        val member = createUser("member-rename@example.com")
        createOrganizationFixture(member, "org_forbid11", "Forbidden organization", OrganizationRole.MEMBER)

        assertThatThrownBy {
            updateOrganizationNameService(member.id, "org_forbid11", "Nope")
        }.isInstanceOf(OrganizationForbiddenException::class.java)
    }

    private fun createUser(email: String, name: String = "김민수"): User = userRepository.save(
        User(
            name = name,
            email = email,
            emailVerified = true,
            image = "https://example.com/$email.png",
        ),
    )

    private fun createOrganizationFixture(
        user: User,
        publicId: String,
        name: String,
        role: OrganizationRole = OrganizationRole.OWNER,
    ): Organization {
        val organization = organizationRepository.save(
            Organization(
                publicId = publicId,
                name = name,
            ),
        )
        organizationMemberRepository.save(
            OrganizationMember(
                organizationId = organization.id,
                userId = user.id,
                role = role,
            ),
        )
        organizationEntitlementRepository.save(
            OrganizationEntitlement(
                organizationId = organization.id,
                planCode = PlanCode.FREE,
            ),
        )
        return organization
    }
}
