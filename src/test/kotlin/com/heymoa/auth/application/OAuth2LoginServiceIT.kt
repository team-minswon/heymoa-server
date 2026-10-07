package com.heymoa.auth.application

import com.heymoa.auth.application.dto.OAuth2LoginCommand
import com.heymoa.auth.domain.AccountProvider
import com.heymoa.auth.infra.persistence.AccountJpaRepository
import com.heymoa.auth.infra.persistence.SessionJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.UserStore
import com.heymoa.support.fixture.WorkspaceMemberStore
import com.heymoa.support.fixture.WorkspaceStore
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
    fun `세션 저장이 실패하면 신규 가입 데이터가 모두 롤백된다`() {
        // `sessions.user_agent` 는 VARCHAR(255) 다 — 넘치면 세션 INSERT 가 DB 에서 막힌다.
        // 목으로 던지게 하면 컨텍스트 캐시 키가 갈라져 스프링이 한 벌 더 뜬다.
        val command = command(userAgent = "a".repeat(256))

        assertThatThrownBy { oauth2LoginService(command) }
            .isInstanceOf(DataAccessException::class.java)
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
