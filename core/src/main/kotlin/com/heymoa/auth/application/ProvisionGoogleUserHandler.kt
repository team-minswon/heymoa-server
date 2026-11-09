package com.heymoa.auth.application

import com.heymoa.auth.application.dto.OAuth2LoginCommand
import com.heymoa.shared.application.event.WorkspaceCreatedEvent
import com.heymoa.user.application.UserRepository
import com.heymoa.user.domain.User
import com.heymoa.workspace.application.WorkspaceMemberRepository
import com.heymoa.workspace.application.WorkspaceRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component

@Component
class ProvisionGoogleUserHandler(
    private val workspaceRepository: WorkspaceRepository,
    private val userRepository: UserRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val eventPublisher: ApplicationEventPublisher,
) {
    operator fun invoke(command: OAuth2LoginCommand): User {
        val workspace = workspaceRepository.save(Workspace.createDefault(command.name, command.language))
        val workspaceId = requireNotNull(workspace.id) { "저장된 워크스페이스 ID가 생성되지 않았습니다." }
        eventPublisher.publishEvent(WorkspaceCreatedEvent(workspaceId))
        val user = userRepository.save(
            User.create(
                name = command.name,
                email = command.email,
                image = command.image,
            ),
        )
        val userId = requireNotNull(user.id) { "저장된 사용자 ID가 생성되지 않았습니다." }
        command.language?.let { userRepository.changeLanguage(userId, it) }
        workspaceMemberRepository.save(
            WorkspaceMember.create(
                workspaceId = workspaceId,
                userId = userId,
                role = WorkspaceMemberRole.ADMIN,
            ),
        )
        return user
    }
}
