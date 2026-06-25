package com.realillust.auth.application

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
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.core.user.DefaultOAuth2User
import org.springframework.security.oauth2.core.user.OAuth2User

class AuthServiceOrganizationIntegrationTest(
    private val authService: AuthService,
    private val userRepository: UserRepository,
    private val accountRepository: AccountRepository,
    private val organizationRepository: OrganizationRepository,
    private val organizationMemberRepository: OrganizationMemberRepository,
    private val organizationEntitlementRepository: OrganizationEntitlementRepository,
) : AbstractIntegrationTest() {

    @Test
    fun `new oauth signup creates default organization in signup transaction`() {
        val result = authService.handleOAuth2Login(
            oauth2User = googleUser(
                sub = "google-new-org-user",
                email = "new-org-user@example.com",
                name = "New Org User",
            ),
            ipAddress = "127.0.0.1",
            userAgent = "test",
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
    fun `existing oauth login does not create another organization`() {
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

        authService.handleOAuth2Login(
            oauth2User = googleUser(
                sub = "google-existing-org-user",
                email = "existing-org-user@example.com",
                name = "Existing Org User Updated",
            ),
            ipAddress = "127.0.0.1",
            userAgent = "test",
        )

        assertThat(organizationRepository.count()).isZero()
        assertThat(organizationMemberRepository.findAllByUserId(user.id)).isEmpty()
    }

    private fun googleUser(sub: String, email: String, name: String): OAuth2User =
        DefaultOAuth2User(
            listOf(SimpleGrantedAuthority("ROLE_USER")),
            mapOf(
                "sub" to sub,
                "email" to email,
                "email_verified" to true,
                "name" to name,
                "picture" to "https://example.com/$sub.png",
            ),
            "sub",
        )
}
