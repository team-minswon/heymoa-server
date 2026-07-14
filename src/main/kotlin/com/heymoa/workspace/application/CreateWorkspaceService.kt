package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.CreateWorkspaceCommand
import com.heymoa.workspace.application.dto.CreateWorkspaceResult
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateWorkspaceService(
    private val workspaceRepository: WorkspaceRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
) {
    @Transactional
    operator fun invoke(command: CreateWorkspaceCommand): CreateWorkspaceResult {
        val workspace = workspaceRepository.save(Workspace.create(command.name, command.description))
        val workspaceId = requireNotNull(workspace.id) { "저장된 워크스페이스 ID가 없습니다." }
        val role = WorkspaceMemberRole.ADMIN
        workspaceMemberRepository.save(
            WorkspaceMember(
                workspaceId = workspaceId,
                userId = command.userId,
                role = role,
            ),
        )
        return CreateWorkspaceResult(
            workspaceId = workspaceId,
            name = workspace.name,
            description = workspace.description,
            role = role,
            isDefault = false,
        )
    }
}
