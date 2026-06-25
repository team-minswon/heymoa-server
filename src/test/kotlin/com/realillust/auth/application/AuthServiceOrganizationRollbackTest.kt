package com.realillust.auth.application

import com.ninjasquad.springmockk.MockkBean
import com.realillust.organization.application.OrganizationService
import com.realillust.support.AbstractIntegrationTest
import com.realillust.user.infra.persistence.UserJpaRepository
import io.mockk.every
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.core.user.DefaultOAuth2User
import org.springframework.security.oauth2.core.user.OAuth2User

class AuthServiceOrganizationRollbackTest(
    private val authService: AuthService,
    private val userJpaRepository: UserJpaRepository,
) : AbstractIntegrationTest() {

    @MockkBean
    private lateinit var organizationService: OrganizationService

    @Test
    fun `new signup rolls back when default organization creation fails`() {
        every {
            organizationService.createDefaultOrganizationForNewUser(any(), any())
        } throws IllegalStateException("organization creation failed")

        assertThatThrownBy {
            authService.handleOAuth2Login(
                oauth2User = googleUser(
                    sub = "google-rollback-user",
                    email = "rollback-user@example.com",
                    name = "Rollback User",
                ),
                ipAddress = "127.0.0.1",
                userAgent = "test",
            )
        }.isInstanceOf(IllegalStateException::class.java)
            .hasMessage("organization creation failed")

        assertThat(userJpaRepository.findAll()).isEmpty()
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
