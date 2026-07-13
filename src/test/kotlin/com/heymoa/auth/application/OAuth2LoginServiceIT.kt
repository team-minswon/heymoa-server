package com.heymoa.auth.application

import com.heymoa.auth.application.dto.OAuth2LoginCommand
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.auth.infra.persistence.AccountJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class OAuth2LoginServiceIT(
    private val oauth2LoginService: OAuth2LoginService,
    private val userJpaRepository: UserJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val accountJpaRepository: AccountJpaRepository,
) : AbstractIntegrationTest() {
    @MockkBean
    private lateinit var sessionRepository: SessionRepository

    @Test
    fun `세션 저장이 실패하면 신규 가입 데이터가 모두 롤백된다`() {
        every { sessionRepository.save(any()) } throws IllegalStateException("세션 저장 실패")

        val command = OAuth2LoginCommand(
            provider = AccountProvider.GOOGLE,
            providerAccountId = "google-account-id",
            email = "hong@example.com",
            name = "홍길동",
            image = null,
            ipAddress = "127.0.0.1",
            userAgent = "test-agent",
        )

        assertThatThrownBy { oauth2LoginService(command) }
            .isInstanceOf(IllegalStateException::class.java)
        assertThat(userJpaRepository.count()).isZero()
        assertThat(workspaceJpaRepository.count()).isZero()
        assertThat(workspaceMemberJpaRepository.count()).isZero()
        assertThat(accountJpaRepository.count()).isZero()
    }
}
