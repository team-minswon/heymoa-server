package com.heymoa.integration

import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import java.util.UUID

data class WorkspaceUserFixture(val workspaceId: String, val userId: String)

/** tool_connections는 workspaces/users FK + 멤버 권한 검증이 있으므로 연동 IT는 먼저 워크스페이스 멤버를 저장한다. */
fun saveWorkspaceMember(
    workspaceJpaRepository: WorkspaceJpaRepository,
    userJpaRepository: UserJpaRepository,
    workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    role: WorkspaceMemberRole = WorkspaceMemberRole.ADMIN,
    name: String = "테스트",
): WorkspaceUserFixture {
    val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
    val workspaceId = requireNotNull(workspace.id)
    val user = userJpaRepository.saveAndFlush(
        User(name, "${UUID.randomUUID()}@example.com", null, workspaceId),
    )
    val userId = requireNotNull(user.id)
    workspaceMemberJpaRepository.saveAndFlush(WorkspaceMember(workspaceId, userId, role))
    return WorkspaceUserFixture(workspaceId, userId)
}
