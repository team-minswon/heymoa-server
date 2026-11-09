package com.heymoa.auth.application

import com.heymoa.auth.application.dto.OAuth2LoginCommand
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.auth.infra.persistence.AccountJpaRepository
import com.heymoa.auth.infra.persistence.SessionJpaRepository
import com.heymoa.shared.domain.Language
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.UserStore
import com.heymoa.support.fixture.WorkspaceMemberStore
import com.heymoa.support.fixture.WorkspaceStore
import com.heymoa.support.log.LogCapture
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataAccessException

class OAuth2LoginServiceIT(
    private val oauth2LoginService: OAuth2LoginService,
    private val userStore: UserStore,
    private val workspaceStore: WorkspaceStore,
    private val workspaceMemberStore: WorkspaceMemberStore,
    private val accountJpaRepository: AccountJpaRepository,
    private val sessionJpaRepository: SessionJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `신규 Google 로그인은 사용자 계정 워크스페이스 멤버십과 세션을 함께 만든다`() {
        oauth2LoginService(command())

        assertThat(userStore.count()).isEqualTo(1)
        assertThat(workspaceStore.count()).isEqualTo(1)
        assertThat(workspaceMemberStore.count()).isEqualTo(1)
        assertThat(accountJpaRepository.count()).isEqualTo(1)
        val user = userStore.findAll().single()
        val workspace = workspaceStore.findAll().single()
        val member = workspaceMemberStore.findAll().single()
        assertThat(member.workspaceId).isEqualTo(workspace.id)
        assertThat(member.userId).isEqualTo(user.id)
        assertThat(member.role).isEqualTo(WorkspaceMemberRole.ADMIN)
        assertThat(sessionJpaRepository.findAll().single().userId).isEqualTo(user.id)
    }

    @Test
    fun `영어 가입은 계정과 기본 이름에 언어를 저장하고 재로그인이 기존 이름을 바꾸지 않는다`() {
        oauth2LoginService(command().copy(language = Language.EN))
        assertThat(userStore.findAll().single().language).isEqualTo(Language.EN)
        val workspace = workspaceStore.findAll().single()
        assertThat(workspace.name).isEqualTo("신규 사용자's workspace")
        oauth2LoginService(command().copy(language = Language.KO))
        assertThat(workspaceStore.findAll().single().name).isEqualTo(workspace.name)
        assertThat(userStore.findAll().single().language).isEqualTo(Language.EN)
    }

    @Test
    fun `긴 외부 프로필과 브라우저 정보로 가입하고 다시 로그인할 수 있다`() {
        val command = command(userAgent = "Instagram Android ".repeat(200)).copy(
            name = "긴 이름".repeat(100),
            image = "https://example.com/" + "a".repeat(4_096),
        )

        val signup = oauth2LoginService(command)
        val login = oauth2LoginService(command)

        assertThat(signup.newUser).isTrue()
        assertThat(login.newUser).isFalse()
        assertThat(login.userId).isEqualTo(signup.userId)
        assertThat(userStore.findAll().single().name).isEqualTo(command.name)
        assertThat(userStore.findAll().single().image).isEqualTo(command.image)
        assertThat(workspaceStore.count()).isEqualTo(1)
        assertThat(sessionJpaRepository.findAll()).hasSize(2).allSatisfy {
            assertThat(it.userAgent).isEqualTo(command.userAgent)
        }
    }

    @Test
    fun `외부 계정 저장이 실패하면 가입 전체를 롤백하고 로그인 성공 로그를 남기지 않는다`() {
        // Google sub의 최대 길이를 넘겨 실제 DB 실패를 유도합니다. 세션의 브라우저 정보는 길이로 실패하면 안 됩니다.
        val command = command().copy(providerAccountId = "a".repeat(256))

        LogCapture(IssueSessionHandler::class).use { capture ->
            assertThatThrownBy { oauth2LoginService(command) }
                .isInstanceOf(DataAccessException::class.java)
            assertThat(capture.lines("OAuth2 로그인 완료")).isEmpty()
        }

        assertThat(userStore.count()).isZero()
        assertThat(workspaceStore.count()).isZero()
        assertThat(workspaceMemberStore.count()).isZero()
        assertThat(accountJpaRepository.count()).isZero()
        assertThat(sessionJpaRepository.count()).isZero()
    }

    private fun command(userAgent: String = "test-agent") = OAuth2LoginCommand(
        provider = AccountProvider.GOOGLE,
        providerAccountId = "new-google-account",
        email = "new@example.com",
        name = "신규 사용자",
        image = null,
        ipAddress = "127.0.0.1",
        userAgent = userAgent,
    )
}
