package com.heymoa.integration.application

import com.heymoa.integration.application.dto.TokenResponse
import com.heymoa.integration.infra.persistence.ToolConnectionJpaRepository
import com.heymoa.shared.domain.ToolProvider
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.commitBehind
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.RemoveWorkspaceMemberService
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager

class PersistToolConnectionHandlerIT(
    private val handler: PersistToolConnectionHandler,
    private val removeWorkspaceMemberService: RemoveWorkspaceMemberService,
    private val toolConnectionJpaRepository: ToolConnectionJpaRepository,
    private val transactionManager: PlatformTransactionManager,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    /**
     * OAuth 콜백은 ADMIN 을 토큰 교환 **전에** 확인하고 저장은 그 뒤에 한다. 그 사이에 추방되면, 저장이 멤버십을
     * 다시 보지 않는 한 추방 뒤에 그 사람의 연동이 생긴다. 추방이 워크스페이스를 잠근 채 커밋하기 전에 저장을 들이밀어
     * 그 순서를 만든다.
     */
    @Test
    fun `추방이 워크스페이스를 잠근 동안 들어온 연동 저장은 추방 뒤에 거절되고 연동이 남지 않는다`() {
        val workspace = fixtures.workspace()
        val workspaceId = requireNotNull(workspace.id)
        val admin = fixtures.addMember(workspace, role = WorkspaceMemberRole.ADMIN)
        val connector = fixtures.addMember(workspace, role = WorkspaceMemberRole.ADMIN)
        // 재연동 경합 — 이미 연결해 둔 사람이 다시 연결하는 중에 추방된다
        fixtures.toolConnection(workspace, connector, ToolProvider.LINEAR)
        var rejected: Throwable? = null

        commitBehind(
            transactionManager,
            held = {
                removeWorkspaceMemberService(workspaceId, requireNotNull(admin.id), requireNotNull(connector.id))
            },
            blocked = {
                rejected = runCatching {
                    handler.upsert(
                        workspaceId,
                        ToolProvider.LINEAR,
                        requireNotNull(connector.id),
                        TokenResponse("at-new"),
                    )
                }.exceptionOrNull()
            },
        )

        assertThat(rejected).isInstanceOf(WorkspaceNotFoundException::class.java)
        assertThat(toolConnectionJpaRepository.findByWorkspaceIdAndProvider(workspaceId, ToolProvider.LINEAR)).isNull()
    }
}
