package com.heymoa.workspace.application

import com.heymoa.user.application.UserRepository
import com.heymoa.user.application.exception.UserNotFoundException
import com.heymoa.workspace.application.dto.CreateWorkspaceCommand
import com.heymoa.workspace.application.dto.CreateWorkspaceResult
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateWorkspaceService(
    private val userRepository: UserRepository,
    private val workspaceRepository: WorkspaceRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: CreateWorkspaceCommand): CreateWorkspaceResult {
        val user = userRepository.findById(command.userId) ?: throw UserNotFoundException()
        val workspace = workspaceRepository.save(Workspace.create(command.name, command.description))
        val workspaceId = requireNotNull(workspace.id) { "저장된 워크스페이스 ID가 없습니다." }
        val role = WorkspaceMemberRole.OWNER
        workspaceMemberRepository.save(
            WorkspaceMember(
                workspaceId = workspaceId,
                userId = command.userId,
                role = role,
            ),
        )
        val isDefault = user.defaultWorkspaceId == null
        if (isDefault) {
            user.changeDefaultWorkspace(workspaceId)
            userRepository.save(user)
        }
        log.info("워크스페이스 생성 완료: userId={}, workspaceId={}", command.userId, workspaceId)
        return CreateWorkspaceResult(
            workspaceId = workspaceId,
            name = workspace.name,
            description = workspace.description,
            role = role,
            isDefault = isDefault,
        )
    }
}
