package com.heymoa.integration

import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import java.util.UUID

/** tool_connections.user_id 는 users(id) FK 이므로 연동 IT는 먼저 유저를 저장한다. */
fun saveUserId(workspaceJpaRepository: WorkspaceJpaRepository, userJpaRepository: UserJpaRepository): String {
    val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
    val user = userJpaRepository.saveAndFlush(
        User("테스트", "${UUID.randomUUID()}@example.com", null, requireNotNull(workspace.id)),
    )
    return requireNotNull(user.id)
}
