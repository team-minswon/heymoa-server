package com.heymoa.workspace.application

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class WorkspaceMemberConcurrencyIT(
    private val changeWorkspaceMemberRoleService: ChangeWorkspaceMemberRoleService,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `관리자 둘이 서로를 동시에 강등해도 관리자가 한 명은 남는다`() {
        val workspace = fixtures.workspace()
        val first = fixtures.user()
        fixtures.member(workspace, first, WorkspaceMemberRole.ADMIN)
        val second = fixtures.user()
        fixtures.member(workspace, second, WorkspaceMemberRole.ADMIN)

        val workspaceId = requireNotNull(workspace.id)
        val firstId = requireNotNull(first.id)
        val secondId = requireNotNull(second.id)

        val demote = { actorId: String, targetId: String ->
            { changeWorkspaceMemberRoleService(workspaceId, actorId, targetId, WorkspaceMemberRole.MEMBER) }
        }

        val results = runConcurrently(demote(firstId, secondId), demote(secondId, firstId))

        val admins = workspaceMemberJpaRepository.countByWorkspaceIdAndRole(workspaceId, WorkspaceMemberRole.ADMIN)
        assertThat(admins).isEqualTo(1L)
        val failures = results.mapNotNull { it.exceptionOrNull() }
        assertThat(failures).hasSize(1)
        assertThat(failures[0]).isInstanceOf(WorkspaceAccessDeniedException::class.java)
    }
}
