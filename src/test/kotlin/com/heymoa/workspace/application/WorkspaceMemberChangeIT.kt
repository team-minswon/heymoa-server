package com.heymoa.workspace.application

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.application.exception.LastWorkspaceAdminException
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceMemberNotFoundException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class WorkspaceMemberChangeIT(
    private val changeWorkspaceMemberRoleService: ChangeWorkspaceMemberRoleService,
    private val removeWorkspaceMemberService: RemoveWorkspaceMemberService,
    private val leaveWorkspaceService: LeaveWorkspaceService,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `관리자가 멤버를 관리자로 올린다`() {
        val workspace = fixtures.workspace()
        val admin = fixtures.user(workspace)
        fixtures.member(workspace, admin, WorkspaceMemberRole.ADMIN)
        val target = fixtures.user(workspace)
        fixtures.member(workspace, target, WorkspaceMemberRole.MEMBER)

        changeWorkspaceMemberRoleService(
            workspaceId = requireNotNull(workspace.id),
            actorUserId = requireNotNull(admin.id),
            targetUserId = requireNotNull(target.id),
            role = WorkspaceMemberRole.ADMIN,
        )

        val updated = workspaceMemberJpaRepository.findByWorkspaceIdAndUserId(
            requireNotNull(workspace.id),
            requireNotNull(target.id),
        )
        assertThat(updated?.role).isEqualTo(WorkspaceMemberRole.ADMIN)
    }

    @Test
    fun `마지막 관리자는 강등할 수 없다`() {
        val workspace = fixtures.workspace()
        val admin = fixtures.user(workspace)
        fixtures.member(workspace, admin, WorkspaceMemberRole.ADMIN)

        assertThatThrownBy {
            changeWorkspaceMemberRoleService(
                workspaceId = requireNotNull(workspace.id),
                actorUserId = requireNotNull(admin.id),
                targetUserId = requireNotNull(admin.id),
                role = WorkspaceMemberRole.MEMBER,
            )
        }.isInstanceOf(LastWorkspaceAdminException::class.java)
    }

    @Test
    fun `관리자가 둘이면 자기를 강등할 수 있다`() {
        val workspace = fixtures.workspace()
        val admin = fixtures.user(workspace)
        fixtures.member(workspace, admin, WorkspaceMemberRole.ADMIN)
        val other = fixtures.user(workspace)
        fixtures.member(workspace, other, WorkspaceMemberRole.ADMIN)

        changeWorkspaceMemberRoleService(
            workspaceId = requireNotNull(workspace.id),
            actorUserId = requireNotNull(admin.id),
            targetUserId = requireNotNull(admin.id),
            role = WorkspaceMemberRole.MEMBER,
        )

        val updated = workspaceMemberJpaRepository.findByWorkspaceIdAndUserId(
            requireNotNull(workspace.id),
            requireNotNull(admin.id),
        )
        assertThat(updated?.role).isEqualTo(WorkspaceMemberRole.MEMBER)
    }

    @Test
    fun `멤버는 역할을 바꿀 수 없다`() {
        val workspace = fixtures.workspace()
        val actor = fixtures.user(workspace)
        fixtures.member(workspace, actor, WorkspaceMemberRole.MEMBER)
        val target = fixtures.user(workspace)
        fixtures.member(workspace, target, WorkspaceMemberRole.MEMBER)

        assertThatThrownBy {
            changeWorkspaceMemberRoleService(
                workspaceId = requireNotNull(workspace.id),
                actorUserId = requireNotNull(actor.id),
                targetUserId = requireNotNull(target.id),
                role = WorkspaceMemberRole.ADMIN,
            )
        }.isInstanceOf(WorkspaceAccessDeniedException::class.java)
    }

    @Test
    fun `멤버가 아닌 대상의 역할 변경은 거부한다`() {
        val workspace = fixtures.workspace()
        val admin = fixtures.user(workspace)
        fixtures.member(workspace, admin, WorkspaceMemberRole.ADMIN)
        val outsider = fixtures.user(workspace)

        assertThatThrownBy {
            changeWorkspaceMemberRoleService(
                workspaceId = requireNotNull(workspace.id),
                actorUserId = requireNotNull(admin.id),
                targetUserId = requireNotNull(outsider.id),
                role = WorkspaceMemberRole.ADMIN,
            )
        }.isInstanceOf(WorkspaceMemberNotFoundException::class.java)
    }

    @Test
    fun `관리자가 멤버를 추방하면 멤버십이 사라진다`() {
        val workspace = fixtures.workspace()
        val admin = fixtures.user(workspace)
        fixtures.member(workspace, admin, WorkspaceMemberRole.ADMIN)
        val target = fixtures.user(workspace)
        fixtures.member(workspace, target, WorkspaceMemberRole.MEMBER)

        removeWorkspaceMemberService(
            workspaceId = requireNotNull(workspace.id),
            actorUserId = requireNotNull(admin.id),
            targetUserId = requireNotNull(target.id),
        )

        assertThat(
            workspaceMemberJpaRepository.findByWorkspaceIdAndUserId(
                requireNotNull(workspace.id),
                requireNotNull(target.id),
            ),
        ).isNull()
    }

    @Test
    fun `추방 경로에 자기 자신을 넣으면 거부한다`() {
        val workspace = fixtures.workspace()
        val admin = fixtures.user(workspace)
        fixtures.member(workspace, admin, WorkspaceMemberRole.ADMIN)
        val other = fixtures.user(workspace)
        fixtures.member(workspace, other, WorkspaceMemberRole.ADMIN)

        assertThatThrownBy {
            removeWorkspaceMemberService(
                workspaceId = requireNotNull(workspace.id),
                actorUserId = requireNotNull(admin.id),
                targetUserId = requireNotNull(admin.id),
            )
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `멤버가 나가면 멤버십이 사라진다`() {
        val workspace = fixtures.workspace()
        val admin = fixtures.user(workspace)
        fixtures.member(workspace, admin, WorkspaceMemberRole.ADMIN)
        val leaver = fixtures.user(workspace)
        fixtures.member(workspace, leaver, WorkspaceMemberRole.MEMBER)

        leaveWorkspaceService(requireNotNull(workspace.id), requireNotNull(leaver.id))

        assertThat(
            workspaceMemberJpaRepository.findByWorkspaceIdAndUserId(
                requireNotNull(workspace.id),
                requireNotNull(leaver.id),
            ),
        ).isNull()
    }

    @Test
    fun `마지막 관리자는 나갈 수 없다`() {
        val workspace = fixtures.workspace()
        val admin = fixtures.user(workspace)
        fixtures.member(workspace, admin, WorkspaceMemberRole.ADMIN)

        assertThatThrownBy {
            leaveWorkspaceService(requireNotNull(workspace.id), requireNotNull(admin.id))
        }.isInstanceOf(LastWorkspaceAdminException::class.java)
    }

    @Test
    fun `떠난 곳이 기본이었으면 가장 먼저 합류한 워크스페이스로 옮긴다`() {
        // user는 fixtures.user(home)으로 만들어져 defaultWorkspaceId가 home이다.
        val home = fixtures.workspace(name = "개인")
        val user = fixtures.user(home)
        fixtures.member(home, user, WorkspaceMemberRole.ADMIN)

        val team = fixtures.workspace(name = "제품팀")
        val teamAdmin = fixtures.user(team)
        fixtures.member(team, teamAdmin, WorkspaceMemberRole.ADMIN)
        fixtures.member(team, user, WorkspaceMemberRole.MEMBER)

        // 기본을 team으로 옮겨 두고 team에서 나간다 → home으로 되돌아와야 한다
        val stored = requireNotNull(userJpaRepository.findById(requireNotNull(user.id)).orElse(null))
        stored.changeDefaultWorkspace(requireNotNull(team.id))
        userJpaRepository.saveAndFlush(stored)

        leaveWorkspaceService(requireNotNull(team.id), requireNotNull(user.id))

        val after = requireNotNull(userJpaRepository.findById(requireNotNull(user.id)).orElse(null))
        assertThat(after.defaultWorkspaceId).isEqualTo(home.id)
    }
}
