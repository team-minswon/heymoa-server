package com.heymoa.auth.application

import com.heymoa.auth.application.dto.ProvisionGoogleUserCommand
import com.heymoa.auth.application.dto.ProvisionedGoogleUser
import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import com.heymoa.workspace.application.WorkspaceMemberRepository
import com.heymoa.workspace.application.WorkspaceRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.springframework.stereotype.Component

@Component
class ProvisionGoogleUserHandler(
    private val workspaceRepository: WorkspaceRepository,
    private val userRepository: UserRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
) {
    operator fun invoke(command: ProvisionGoogleUserCommand): ProvisionedGoogleUser {
        val workspace = workspaceRepository.save(Workspace.createDefault(command.name))
        val workspaceId = requireNotNull(workspace.id) { "저장된 워크스페이스 ID가 생성되지 않았습니다." }
        val user = userRepository.save(
            User(
                name = command.name,
                email = command.email,
                image = command.image,
                defaultWorkspaceId = workspaceId,
            ),
        )
        val userId = requireNotNull(user.id) { "저장된 사용자 ID가 생성되지 않았습니다." }
        workspaceMemberRepository.save(
            WorkspaceMember(
                workspaceId = workspaceId,
                userId = userId,
                role = WorkspaceMemberRole.OWNER,
            ),
        )
        return ProvisionedGoogleUser(user = user, defaultWorkspaceId = workspaceId)
    }
}
