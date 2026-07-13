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
}
