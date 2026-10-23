package com.heymoa.workspace.application

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.runConcurrently
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.WorkspaceMemberStore
import com.heymoa.workspace.application.exception.LastWorkspaceAdminException
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceMemberNotFoundException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class WorkspaceMemberConcurrencyIT(
    private val changeWorkspaceMemberRoleService: ChangeWorkspaceMemberRoleService,
    private val leaveWorkspaceService: LeaveWorkspaceService,
    private val removeWorkspaceMemberService: RemoveWorkspaceMemberService,
    private val acceptWorkspaceInvitationService: AcceptWorkspaceInvitationService,
    private val workspaceMemberStore: WorkspaceMemberStore,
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

        val admins = workspaceMemberStore.countByWorkspaceIdAndRole(workspaceId, WorkspaceMemberRole.ADMIN)
        assertThat(admins).isEqualTo(1L)
        val failures = results.mapNotNull { it.exceptionOrNull() }
        assertThat(failures).hasSize(1)
        assertThat(failures[0]).isInstanceOf(WorkspaceAccessDeniedException::class.java)
    }

    @Test
    fun `관리자 둘이 동시에 나가도 관리자가 한 명은 남는다`() {
        val workspace = fixtures.workspace()
        val workspaceId = requireNotNull(workspace.id)
        val first = requireNotNull(fixtures.addMember(workspace, "첫째", WorkspaceMemberRole.ADMIN).id)
        val second = requireNotNull(fixtures.addMember(workspace, "둘째", WorkspaceMemberRole.ADMIN).id)

        val results = runConcurrently(
            { leaveWorkspaceService(workspaceId, first, "제품팀") },
            { leaveWorkspaceService(workspaceId, second, "제품팀") },
        )

        assertThat(results.count { it.isSuccess }).isEqualTo(1)
        assertThat(results.mapNotNull { it.exceptionOrNull() }).allMatch { it is LastWorkspaceAdminException }
        assertThat(workspaceMemberStore.countByWorkspaceIdAndRole(workspaceId, WorkspaceMemberRole.ADMIN)).isEqualTo(1L)
    }

    @Test
    fun `관리자가 나가는 사이 다른 관리자가 자신을 강등해도 관리자가 한 명은 남는다`() {
        val workspace = fixtures.workspace()
        val workspaceId = requireNotNull(workspace.id)
        val leaver = requireNotNull(fixtures.addMember(workspace, "나가는 관리자", WorkspaceMemberRole.ADMIN).id)
        val demoter = requireNotNull(fixtures.addMember(workspace, "내려가는 관리자", WorkspaceMemberRole.ADMIN).id)

        val results = runConcurrently(
            { leaveWorkspaceService(workspaceId, leaver, "제품팀") },
            { changeWorkspaceMemberRoleService(workspaceId, demoter, demoter, WorkspaceMemberRole.MEMBER) },
        )

        assertThat(results.count { it.isSuccess }).isEqualTo(1)
        assertThat(results.mapNotNull { it.exceptionOrNull() }).allMatch { it is LastWorkspaceAdminException }
        assertThat(workspaceMemberStore.countByWorkspaceIdAndRole(workspaceId, WorkspaceMemberRole.ADMIN)).isEqualTo(1L)
    }

    @Test
    fun `추방과 스스로 나가기가 겹쳐도 멤버 행은 한 번만 지워지고 진 쪽은 멤버 없음으로 거절된다`() {
        val workspace = fixtures.workspace()
        val workspaceId = requireNotNull(workspace.id)
        val admin = requireNotNull(fixtures.addMember(workspace, "관리자", WorkspaceMemberRole.ADMIN).id)
        val target = requireNotNull(fixtures.addMember(workspace, "대상").id)

        val (removed, left) = runConcurrently(
            { removeWorkspaceMemberService(workspaceId, admin, target) },
            { leaveWorkspaceService(workspaceId, target, "제품팀") },
        )

        assertThat(listOf(removed, left).count { it.isSuccess }).isEqualTo(1)
        // 추방이 지면 대상이 없고, 나가기가 지면 비멤버에게 워크스페이스를 숨긴다
        removed.exceptionOrNull()?.let { assertThat(it).isInstanceOf(WorkspaceMemberNotFoundException::class.java) }
        left.exceptionOrNull()?.let { assertThat(it).isInstanceOf(WorkspaceNotFoundException::class.java) }
        assertThat(workspaceMemberStore.findByWorkspaceIdAndUserId(workspaceId, target)).isNull()
        assertThat(workspaceMemberStore.findByWorkspaceIdAndUserId(workspaceId, admin)).isNotNull()
    }

    /**
     * 수락은 워크스페이스를 잠그지 않습니다. 관리자를 늘리기만 하니 불변식을 깰 수는 없지만, 나가기가 커밋 전 수락을 못 보고
     * 거절하거나 본 뒤 통과하는 두 갈래가 모두 「관리자 ≥ 1」로 끝나야 합니다.
     */
    @Test
    fun `관리자 초대 수락과 유일한 관리자의 나가기가 겹쳐도 관리자가 0명이 되지 않는다`() {
        repeat(ROUNDS) {
            val workspace = fixtures.workspace()
            val workspaceId = requireNotNull(workspace.id)
            val admin = requireNotNull(fixtures.addMember(workspace, "관리자", WorkspaceMemberRole.ADMIN).id)
            val invitee = requireNotNull(fixtures.user("피초대자").id)
            val invitation = fixtures.invitation(workspace, admin, invitee, role = WorkspaceMemberRole.ADMIN)

            val (accepted, left) = runConcurrently(
                { acceptWorkspaceInvitationService(requireNotNull(invitation.id), invitee) },
                { leaveWorkspaceService(workspaceId, admin, "제품팀") },
            )

            assertThat(accepted.isSuccess).isTrue()
            left.exceptionOrNull()?.let { assertThat(it).isInstanceOf(LastWorkspaceAdminException::class.java) }
            val admins = workspaceMemberStore.countByWorkspaceIdAndRole(workspaceId, WorkspaceMemberRole.ADMIN)
            assertThat(admins).isEqualTo(if (left.isSuccess) 1L else 2L)
        }
    }

    private companion object {
        const val ROUNDS = 5
    }
}
