package com.heymoa.integration.application

import com.heymoa.integration.application.exception.IntegrationNotFoundException
import com.heymoa.integration.domain.ToolConnection
import com.heymoa.integration.infra.persistence.ToolConnectionEntity
import com.heymoa.integration.infra.persistence.ToolConnectionJpaRepository
import com.heymoa.shared.domain.ToolProvider
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class DisconnectToolServiceIT(
    private val service: DisconnectToolService,
    private val toolConnectionJpaRepository: ToolConnectionJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    /** tool_connections는 workspaces/users FK + 멤버 권한 검증이 있으므로 워크스페이스 멤버를 먼저 저장한다. */
    private fun fixture(role: WorkspaceMemberRole = WorkspaceMemberRole.ADMIN): Pair<String, String> =
        fixtures.workspace().let { workspace ->
            requireNotNull(workspace.id) to requireNotNull(fixtures.addMember(workspace, role = role).id)
        }

    @Test
    fun `ADMIN이 연동을 해제하면 삭제된다`() {
        val (workspaceId, userId) = fixture()
        toolConnectionJpaRepository.saveAndFlush(
            ToolConnectionEntity.from(
                ToolConnection.create(
                    workspaceId,
                    ToolProvider.LINEAR,
                    userId,
                    "enc-access",
                    "enc-refresh",
                    null,
                    "read",
                ),
            ),
        )

        service(workspaceId, userId, ToolProvider.LINEAR)

        assertThat(
            toolConnectionJpaRepository.findByWorkspaceIdAndProvider(workspaceId, ToolProvider.LINEAR),
        ).isNull()
    }

    @Test
    fun `MEMBER는 연동을 해제할 수 없다`() {
        val (workspaceId, userId) = fixture(role = WorkspaceMemberRole.MEMBER)

        assertThatThrownBy { service(workspaceId, userId, ToolProvider.LINEAR) }
            .isInstanceOf(WorkspaceAccessDeniedException::class.java)
    }

    @Test
    fun `연동이 없으면 예외를 던진다`() {
        val (workspaceId, userId) = fixture()

        assertThatThrownBy { service(workspaceId, userId, ToolProvider.GITHUB) }
            .isInstanceOf(IntegrationNotFoundException::class.java)
    }
}
