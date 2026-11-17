package com.heymoa.workspace.infra.persistence

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.UserStore
import com.heymoa.support.fixture.WorkspaceMemberStore
import com.heymoa.support.fixture.WorkspaceStore
import com.heymoa.user.domain.User
import com.heymoa.workspace.application.WorkspaceQueryDao
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class WorkspaceQueryDaoIT(
    private val workspaceQueryDao: WorkspaceQueryDao,
    private val workspaceStore: WorkspaceStore,
    private val workspaceMemberStore: WorkspaceMemberStore,
    private val userStore: UserStore,
) : AbstractIntegrationTest() {
    @Test
    fun `참여 워크스페이스만 합류한 순서로 조회한다`() {
        val oldWorkspace = workspaceStore.saveAndFlush(Workspace.create("오래된 팀"))
        val newWorkspace = workspaceStore.saveAndFlush(Workspace.create("새 팀", "설명"))
        val outsiderWorkspace = workspaceStore.saveAndFlush(Workspace.create("외부 워크스페이스"))
        val oldWorkspaceId = requireNotNull(oldWorkspace.id)
        val newWorkspaceId = requireNotNull(newWorkspace.id)
        val outsiderWorkspaceId = requireNotNull(outsiderWorkspace.id)
        val firstUser = userStore.saveAndFlush(User.create("첫 번째 사용자", "first@example.com", null))
        val secondUser = userStore.saveAndFlush(User.create("두 번째 사용자", "second@example.com", null))
        val firstUserId = requireNotNull(firstUser.id)
        val secondUserId = requireNotNull(secondUser.id)

        workspaceMemberStore.saveAndFlush(
            WorkspaceMember.create(newWorkspaceId, firstUserId, WorkspaceMemberRole.ADMIN),
        )
        workspaceMemberStore.saveAndFlush(
            WorkspaceMember.create(oldWorkspaceId, firstUserId, WorkspaceMemberRole.MEMBER),
        )
        workspaceMemberStore.saveAndFlush(
            WorkspaceMember.create(outsiderWorkspaceId, secondUserId, WorkspaceMemberRole.ADMIN),
        )

        val result = workspaceQueryDao.findAllByUserId(firstUserId)

        assertThat(result.map { it.workspaceId }).containsExactly(newWorkspaceId, oldWorkspaceId)
        assertThat(result.map { it.role }).containsExactly(WorkspaceMemberRole.ADMIN, WorkspaceMemberRole.MEMBER)
    }

    @Test
    fun `멤버만 워크스페이스 상세 정보를 조회한다`() {
        val targetWorkspace = workspaceStore.saveAndFlush(Workspace.create("제품팀", "회의 기록"))
        val outsiderWorkspace = workspaceStore.saveAndFlush(Workspace.create("외부 워크스페이스"))
        val targetWorkspaceId = requireNotNull(targetWorkspace.id)
        val outsiderWorkspaceId = requireNotNull(outsiderWorkspace.id)
        val member = userStore.saveAndFlush(User.create("멤버", "detail-member@example.com", null))
        val outsider = userStore.saveAndFlush(User.create("외부 사용자", "detail-outsider@example.com", null))
        val memberId = requireNotNull(member.id)
        val outsiderId = requireNotNull(outsider.id)
        workspaceMemberStore.saveAllAndFlush(
            listOf(
                WorkspaceMember.create(targetWorkspaceId, memberId, WorkspaceMemberRole.MEMBER),
                WorkspaceMember.create(outsiderWorkspaceId, outsiderId, WorkspaceMemberRole.ADMIN),
            ),
        )

        val result = workspaceQueryDao.findByWorkspaceIdAndUserId(targetWorkspaceId, memberId)
        val outsiderResult = workspaceQueryDao.findByWorkspaceIdAndUserId(targetWorkspaceId, outsiderId)

        assertThat(result).isNotNull
        assertThat(result?.workspaceId).isEqualTo(targetWorkspaceId)
        assertThat(result?.name).isEqualTo("제품팀")
        assertThat(result?.description).isEqualTo("회의 기록")
        assertThat(result?.role).isEqualTo(WorkspaceMemberRole.MEMBER)
        assertThat(outsiderResult).isNull()
    }
}
