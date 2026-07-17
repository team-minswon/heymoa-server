package com.heymoa.auth.application

import com.heymoa.auth.application.dto.OAuth2LoginCommand
import com.heymoa.auth.application.dto.OAuth2LoginResult
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.auth.infra.persistence.AccountJpaRepository
import com.heymoa.auth.infra.persistence.SessionJpaRepository
import com.heymoa.auth.infra.persistence.SignupTicketJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class OAuth2LoginServiceIT(
    private val oauth2LoginService: OAuth2LoginService,
    private val signupTicketTokenHandler: SignupTicketTokenHandler,
    private val signupTicketJpaRepository: SignupTicketJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val accountJpaRepository: AccountJpaRepository,
    private val sessionJpaRepository: SessionJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `신규 Google 인증은 가입 데이터를 만들지 않고 가입 티켓만 만든다`() {
        val result = oauth2LoginService(command())

        assertThat(result).isInstanceOf(OAuth2LoginResult.SignupRequired::class.java)
        val signup = result as OAuth2LoginResult.SignupRequired
        val ticket = signupTicketJpaRepository.findByTokenDigest(
            signupTicketTokenHandler.digest(signup.signupTicket),
        )
        assertThat(ticket).isNotNull
        assertThat(ticket?.email).isEqualTo("new@example.com")
        assertThat(userJpaRepository.count()).isZero()
        assertThat(workspaceJpaRepository.count()).isZero()
        assertThat(workspaceMemberJpaRepository.count()).isZero()
        assertThat(accountJpaRepository.count()).isZero()
        assertThat(sessionJpaRepository.count()).isZero()
    }

    @Test
    fun `가입 전 Google 재인증은 같은 티켓 행의 토큰을 회전한다`() {
        val first = oauth2LoginService(command()) as OAuth2LoginResult.SignupRequired
        val second = oauth2LoginService(command()) as OAuth2LoginResult.SignupRequired

        assertThat(signupTicketJpaRepository.count()).isEqualTo(1)
        assertThat(signupTicketJpaRepository.findByTokenDigest(signupTicketTokenHandler.digest(first.signupTicket)))
            .isNull()
        val rotated = signupTicketJpaRepository.findByTokenDigest(
            signupTicketTokenHandler.digest(second.signupTicket),
        )
        assertThat(rotated?.tokenVersion).isEqualTo(2)
    }

    private fun command() = OAuth2LoginCommand(
        provider = AccountProvider.GOOGLE,
        providerAccountId = "new-google-account",
        email = " New@Example.COM ",
        emailVerified = true,
        name = "신규 사용자",
        image = null,
        ipAddress = "127.0.0.1",
        userAgent = "test-agent",
        returnTo = "/",
    )
}
