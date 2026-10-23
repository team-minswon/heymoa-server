package com.heymoa.integration.application

import com.heymoa.integration.infra.persistence.ToolConnectionJpaRepository
import com.heymoa.shared.domain.ToolProvider
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.LeaveWorkspaceService
import com.heymoa.workspace.application.RemoveWorkspaceMemberService
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

class RevokeToolConnectionsOnMembershipEndedIT(
    private val removeWorkspaceMemberService: RemoveWorkspaceMemberService,
    private val leaveWorkspaceService: LeaveWorkspaceService,
    private val toolConnectionJpaRepository: ToolConnectionJpaRepository,
    private val transactionManager: PlatformTransactionManager,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `추방하면 추방된 사람이 연결한 연동이 사라진다`() {
        val workspace = fixtures.workspace()
        val admin = fixtures.addMember(workspace, role = WorkspaceMemberRole.ADMIN)
        val connector = fixtures.addMember(workspace, role = WorkspaceMemberRole.ADMIN)
        fixtures.toolConnection(workspace, connector, ToolProvider.GITHUB)

        removeWorkspaceMemberService(
            workspaceId = requireNotNull(workspace.id),
            actorUserId = requireNotNull(admin.id),
            targetUserId = requireNotNull(connector.id),
        )

        assertThat(
            toolConnectionJpaRepository.findByWorkspaceIdAndProvider(requireNotNull(workspace.id), ToolProvider.GITHUB),
        ).isNull()
    }

    @Test
    fun `스스로 나가도 그 사람이 연결한 연동이 사라진다`() {
        val workspace = fixtures.workspace()
        fixtures.addMember(workspace, role = WorkspaceMemberRole.ADMIN)
        val connector = fixtures.addMember(workspace, role = WorkspaceMemberRole.ADMIN)
        fixtures.toolConnection(workspace, connector, ToolProvider.LINEAR)

        leaveWorkspaceService(requireNotNull(workspace.id), requireNotNull(connector.id), "제품팀")

        assertThat(
            toolConnectionJpaRepository.findByWorkspaceIdAndProvider(requireNotNull(workspace.id), ToolProvider.LINEAR),
        ).isNull()
    }

    @Test
    fun `다른 사람이 연결한 연동은 남는다`() {
        val workspace = fixtures.workspace()
        val stayer = fixtures.addMember(workspace, role = WorkspaceMemberRole.ADMIN)
        val leaver = fixtures.addMember(workspace, role = WorkspaceMemberRole.ADMIN)
        fixtures.toolConnection(workspace, stayer, ToolProvider.GITHUB)
        fixtures.toolConnection(workspace, leaver, ToolProvider.LINEAR)

        leaveWorkspaceService(requireNotNull(workspace.id), requireNotNull(leaver.id), "제품팀")

        val workspaceId = requireNotNull(workspace.id)
        assertThat(toolConnectionJpaRepository.findByWorkspaceIdAndProvider(workspaceId, ToolProvider.GITHUB))
            .isNotNull()
        assertThat(toolConnectionJpaRepository.findByWorkspaceIdAndProvider(workspaceId, ToolProvider.LINEAR))
            .isNull()
    }

    @Test
    fun `같은 사람이 다른 워크스페이스에 연결한 연동은 남는다`() {
        val left = fixtures.workspace()
        val other = fixtures.workspace()
        fixtures.addMember(left, role = WorkspaceMemberRole.ADMIN)
        val connector = fixtures.addMember(left, role = WorkspaceMemberRole.ADMIN)
        fixtures.member(other, connector, WorkspaceMemberRole.ADMIN)
        fixtures.toolConnection(left, connector, ToolProvider.LINEAR)
        fixtures.toolConnection(other, connector, ToolProvider.LINEAR)

        leaveWorkspaceService(requireNotNull(left.id), requireNotNull(connector.id), "제품팀")

        assertThat(
            toolConnectionJpaRepository.findByWorkspaceIdAndProvider(requireNotNull(other.id), ToolProvider.LINEAR),
        )
            .isNotNull()
    }

    /** 동기 리스너다 — 같은 트랜잭션에서 해제되고, 그 트랜잭션이 롤백되면 해제도 되돌려진다. 커밋 뒤 리스너면 아래 첫 단언이 깨진다. */
    @Test
    fun `추방을 감싼 트랜잭션이 롤백되면 연동 해제도 함께 되돌려진다`() {
        val workspace = fixtures.workspace()
        val admin = fixtures.addMember(workspace, role = WorkspaceMemberRole.ADMIN)
        val connector = fixtures.addMember(workspace, role = WorkspaceMemberRole.ADMIN)
        fixtures.toolConnection(workspace, connector, ToolProvider.GITHUB)
        val workspaceId = requireNotNull(workspace.id)

        TransactionTemplate(transactionManager).execute { status ->
            removeWorkspaceMemberService(workspaceId, requireNotNull(admin.id), requireNotNull(connector.id))
            assertThat(toolConnectionJpaRepository.findByWorkspaceIdAndProvider(workspaceId, ToolProvider.GITHUB))
                .isNull()
            status.setRollbackOnly()
        }

        assertThat(toolConnectionJpaRepository.findByWorkspaceIdAndProvider(workspaceId, ToolProvider.GITHUB))
            .isNotNull()
    }
}
