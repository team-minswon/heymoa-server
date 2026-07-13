package com.heymoa.workspace.infra.persistence

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.application.WorkspaceQueryDao
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class WorkspaceQueryDaoIntegrationTest(
    private val workspaceQueryDao: WorkspaceQueryDao,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val userJpaRepository: UserJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    @DisplayName("참여 워크스페이스만 기본값 우선으로 조회한다")
    fun findParticipatingWorkspacesWithDefaultFirst() {
        val defaultWorkspace = workspaceJpaRepository.saveAndFlush(Workspace("기본 워크스페이스"))
        val otherWorkspace = workspaceJpaRepository.saveAndFlush(Workspace("다른 워크스페이스", "설명"))
        val outsiderWorkspace = workspaceJpaRepository.saveAndFlush(Workspace("외부 워크스페이스"))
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

        assertEquals(listOf(defaultWorkspaceId, otherWorkspaceId), result.map { it.workspaceId })
        assertEquals(listOf(true, false), result.map { it.isDefault })
        assertEquals(listOf(WorkspaceMemberRole.ADMIN, WorkspaceMemberRole.MEMBER), result.map { it.role })
    }
}
