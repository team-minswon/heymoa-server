package com.heymoa.workspace.infra.persistence

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.application.WorkspaceQueryDao
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class WorkspaceQueryDaoIT(
    private val workspaceQueryDao: WorkspaceQueryDao,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val userJpaRepository: UserJpaRepository,
) : AbstractIntegrationTest() {
    /**
     * **정렬 기준이 워크스페이스가 아니라 멤버십이라는 것이 이 테스트의 전부다.**
     * 먼저 만들어진 워크스페이스에 나중에 합류하도록 일부러 어긋나게 세운다 —
     * `workspace.createdAt`으로 정렬하면 「오래된 팀」이 앞에 와서 깨진다.
     */
    @Test
    fun `참여 워크스페이스만 합류한 순서로 조회한다`() {
        val oldWorkspace = workspaceJpaRepository.saveAndFlush(Workspace.create("오래된 팀"))
        val newWorkspace = workspaceJpaRepository.saveAndFlush(Workspace.create("새 팀", "설명"))
        val outsiderWorkspace = workspaceJpaRepository.saveAndFlush(Workspace.create("외부 워크스페이스"))
        val oldWorkspaceId = requireNotNull(oldWorkspace.id)
        val newWorkspaceId = requireNotNull(newWorkspace.id)
        val outsiderWorkspaceId = requireNotNull(outsiderWorkspace.id)
        val firstUser = userJpaRepository.saveAndFlush(User("첫 번째 사용자", "first@example.com", null))
        val secondUser = userJpaRepository.saveAndFlush(User("두 번째 사용자", "second@example.com", null))
        val firstUserId = requireNotNull(firstUser.id)
        val secondUserId = requireNotNull(secondUser.id)

        // 새 팀에 먼저 합류하고 오래된 팀에 나중에 합류한다
        workspaceMemberJpaRepository.saveAndFlush(
            WorkspaceMember(newWorkspaceId, firstUserId, WorkspaceMemberRole.ADMIN),
        )
        workspaceMemberJpaRepository.saveAndFlush(
            WorkspaceMember(oldWorkspaceId, firstUserId, WorkspaceMemberRole.MEMBER),
        )
        workspaceMemberJpaRepository.saveAndFlush(
            WorkspaceMember(outsiderWorkspaceId, secondUserId, WorkspaceMemberRole.ADMIN),
        )

        val result = workspaceQueryDao.findAllByUserId(firstUserId)

        assertThat(result.map { it.workspaceId }).containsExactly(newWorkspaceId, oldWorkspaceId)
        assertThat(result.map { it.role }).containsExactly(WorkspaceMemberRole.ADMIN, WorkspaceMemberRole.MEMBER)
    }

    @Test
    fun `멤버만 워크스페이스 상세 정보를 조회한다`() {
        val targetWorkspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀", "회의 기록"))
        val outsiderWorkspace = workspaceJpaRepository.saveAndFlush(Workspace.create("외부 워크스페이스"))
        val targetWorkspaceId = requireNotNull(targetWorkspace.id)
        val outsiderWorkspaceId = requireNotNull(outsiderWorkspace.id)
        val member = userJpaRepository.saveAndFlush(User("멤버", "detail-member@example.com", null))
        val outsider = userJpaRepository.saveAndFlush(User("외부 사용자", "detail-outsider@example.com", null))
        val memberId = requireNotNull(member.id)
        val outsiderId = requireNotNull(outsider.id)
        workspaceMemberJpaRepository.saveAllAndFlush(
            listOf(
                WorkspaceMember(targetWorkspaceId, memberId, WorkspaceMemberRole.MEMBER),
                WorkspaceMember(outsiderWorkspaceId, outsiderId, WorkspaceMemberRole.ADMIN),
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
