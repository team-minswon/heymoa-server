package com.realillust.auth.application

import com.realillust.auth.application.dto.OAuth2LoginCommand
import com.realillust.auth.domain.Account
import com.realillust.organization.application.OrganizationEntitlementRepository
import com.realillust.organization.application.OrganizationMemberRepository
import com.realillust.organization.application.OrganizationRepository
import com.realillust.organization.domain.OrganizationRole
import com.realillust.organization.domain.PlanCode
import com.realillust.support.AbstractIntegrationTest
import com.realillust.user.application.UserRepository
import com.realillust.user.domain.User
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class OAuth2LoginServiceOrganizationIntegrationTest(
    private val oauth2LoginService: OAuth2LoginService,
    private val userRepository: UserRepository,
    private val accountRepository: AccountRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
) : AbstractIntegrationTest() {

    @Test
    fun `신규 OAuth 가입 시 가입 트랜잭션에서 기본 조직을 생성한다`() {
        val result = oauth2LoginService(
            command = googleLoginCommand(
                providerAccountId = "google-new-org-user",
                email = "new-org-user@example.com",
                name = "New Org User",
            ),
        )

        val memberships = organizationMemberRepository.findAllByUserId(result.user.id)
        val membership = memberships.single()
        val entitlement = organizationEntitlementRepository.findByOrganizationId(membership.organizationId)

        assertThat(organizationRepository.count()).isEqualTo(1)
        assertThat(membership.role).isEqualTo(OrganizationRole.OWNER)
        assertThat(entitlement).isNotNull
        assertThat(entitlement?.planCode).isEqualTo(PlanCode.FREE)
        assertThat(result.user.name).isEqualTo("New Org User")
    }

    @Test
    fun `기존 OAuth 로그인 시 추가 조직을 생성하지 않는다`() {
        val user = userRepository.save(
            User(
                name = "Existing Org User",
                email = "existing-org-user@example.com",
                emailVerified = true,
                image = null,
            ),
        )
        accountRepository.save(
            Account(
                userId = user.id,
                providerId = "google",
                accountId = "google-existing-org-user",
            ),
        )

        oauth2LoginService(
            command = googleLoginCommand(
                providerAccountId = "google-existing-org-user",
                email = "existing-org-user@example.com",
                name = "Existing Org User Updated",
            ),
        )

        assertThat(organizationRepository.count()).isZero()
        assertThat(organizationMemberRepository.findAllByUserId(user.id)).isEmpty()
    }

    private fun googleLoginCommand(providerAccountId: String, email: String, name: String): OAuth2LoginCommand =
        OAuth2LoginCommand(
            providerAccountId = providerAccountId,
            email = email,
            name = name,
            image = "https://example.com/$providerAccountId.png",
            emailVerified = true,
            ipAddress = "127.0.0.1",
            userAgent = "test",
        )
}
