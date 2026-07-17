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
    @Test
    fun `참여 워크스페이스만 기본값 우선으로 조회한다`() {
        val defaultWorkspace = workspaceJpaRepository.saveAndFlush(Workspace.create("기본 워크스페이스"))
        val otherWorkspace = workspaceJpaRepository.saveAndFlush(Workspace.create("다른 워크스페이스", "설명"))
        val outsiderWorkspace = workspaceJpaRepository.saveAndFlush(Workspace.create("외부 워크스페이스"))
        val defaultWorkspaceId = requireNotNull(defaultWorkspace.id)
        val otherWorkspaceId = requireNotNull(otherWorkspace.id)
        val outsiderWorkspaceId = requireNotNull(outsiderWorkspace.id)
        val firstUser = userJpaRepository.saveAndFlush(
            User("첫 번째 사용자", "first@example.com", null, defaultWorkspaceId),
        )
        val secondUser = userJpaRepository.saveAndFlush(
            User("두 번째 사용자", "second@example.com", null, outsiderWorkspaceId),
        )
        val firstUserId = requireNotNull(firstUser.id)
        val secondUserId = requireNotNull(secondUser.id)
        workspaceMemberJpaRepository.saveAllAndFlush(
            listOf(
                WorkspaceMember(defaultWorkspaceId, firstUserId, WorkspaceMemberRole.ADMIN),
                WorkspaceMember(otherWorkspaceId, firstUserId, WorkspaceMemberRole.MEMBER),
                WorkspaceMember(outsiderWorkspaceId, secondUserId, WorkspaceMemberRole.ADMIN),
            ),
        )

        val result = workspaceQueryDao.findAllByUserId(firstUserId)

        assertThat(result.map { it.workspaceId }).containsExactly(defaultWorkspaceId, otherWorkspaceId)
        assertThat(result.map { it.isDefault }).containsExactly(true, false)
        assertThat(result.map { it.role }).containsExactly(WorkspaceMemberRole.ADMIN, WorkspaceMemberRole.MEMBER)
    }

    @Test
    fun `멤버만 워크스페이스 상세 정보를 조회한다`() {
        val defaultWorkspace = workspaceJpaRepository.saveAndFlush(Workspace.create("기본 워크스페이스"))
        val targetWorkspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀", "회의 기록"))
        val outsiderWorkspace = workspaceJpaRepository.saveAndFlush(Workspace.create("외부 워크스페이스"))
        val defaultWorkspaceId = requireNotNull(defaultWorkspace.id)
        val targetWorkspaceId = requireNotNull(targetWorkspace.id)
        val outsiderWorkspaceId = requireNotNull(outsiderWorkspace.id)
        val member = userJpaRepository.saveAndFlush(
            User("멤버", "detail-member@example.com", null, defaultWorkspaceId),
        )
        val outsider = userJpaRepository.saveAndFlush(
            User("외부 사용자", "detail-outsider@example.com", null, outsiderWorkspaceId),
        )
        val memberId = requireNotNull(member.id)
        val outsiderId = requireNotNull(outsider.id)
        workspaceMemberJpaRepository.saveAllAndFlush(
            listOf(
                WorkspaceMember(defaultWorkspaceId, memberId, WorkspaceMemberRole.ADMIN),
                WorkspaceMember(targetWorkspaceId, memberId, WorkspaceMemberRole.MEMBER),
                WorkspaceMember(outsiderWorkspaceId, outsiderId, WorkspaceMemberRole.ADMIN),
            ),
        )

        val defaultResult = workspaceQueryDao.findByWorkspaceIdAndUserId(defaultWorkspaceId, memberId)
        val result = workspaceQueryDao.findByWorkspaceIdAndUserId(targetWorkspaceId, memberId)
        val outsiderResult = workspaceQueryDao.findByWorkspaceIdAndUserId(targetWorkspaceId, outsiderId)

        assertThat(defaultResult?.role).isEqualTo(WorkspaceMemberRole.ADMIN)
        assertThat(defaultResult?.isDefault).isTrue()
        assertThat(result).isNotNull
        assertThat(result?.workspaceId).isEqualTo(targetWorkspaceId)
        assertThat(result?.name).isEqualTo("제품팀")
        assertThat(result?.description).isEqualTo("회의 기록")
        assertThat(result?.role).isEqualTo(WorkspaceMemberRole.MEMBER)
        assertThat(result?.isDefault).isFalse()
        assertThat(outsiderResult).isNull()
    }

    @Test
    fun `기본 워크스페이스가 없으면 모든 참여 워크스페이스를 기본이 아닌 것으로 조회한다`() {
        val firstWorkspace = workspaceJpaRepository.saveAndFlush(Workspace.create("첫 워크스페이스"))
        val secondWorkspace = workspaceJpaRepository.saveAndFlush(Workspace.create("두 번째 워크스페이스"))
        val user = userJpaRepository.saveAndFlush(
            User("기본값 없는 사용자", "no-default@example.com", null, null),
        )
        val userId = requireNotNull(user.id)
        workspaceMemberJpaRepository.saveAllAndFlush(
            listOf(
                WorkspaceMember(requireNotNull(firstWorkspace.id), userId, WorkspaceMemberRole.OWNER),
                WorkspaceMember(requireNotNull(secondWorkspace.id), userId, WorkspaceMemberRole.MEMBER),
            ),
        )

        val result = workspaceQueryDao.findAllByUserId(userId)

        assertThat(result.map { it.workspaceId })
            .containsExactly(firstWorkspace.id, secondWorkspace.id)
        assertThat(result.map { it.isDefault }).containsExactly(false, false)
        assertThat(result.map { it.role })
            .containsExactly(WorkspaceMemberRole.OWNER, WorkspaceMemberRole.MEMBER)
    }
}
