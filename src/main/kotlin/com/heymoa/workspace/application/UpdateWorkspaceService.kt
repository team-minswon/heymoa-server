package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.UpdateWorkspaceCommand
import com.heymoa.workspace.application.dto.UpdateWorkspaceResult
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class UpdateWorkspaceService(
    private val workspaceRepository: WorkspaceRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: UpdateWorkspaceCommand): UpdateWorkspaceResult {
        val member = workspaceMemberRepository.findByWorkspaceIdAndUserId(command.workspaceId, command.userId)
            ?: throw WorkspaceNotFoundException()
        if (member.role != WorkspaceMemberRole.ADMIN) {
            throw WorkspaceAccessDeniedException()
        }
        val workspace = workspaceRepository.findById(command.workspaceId) ?: throw WorkspaceNotFoundException()
        workspace.update(command.name, command.description)
        val savedWorkspace = workspaceRepository.save(workspace)
        log.info(
            "워크스페이스 수정 완료: userId={}, workspaceId={}",
            command.userId,
            command.workspaceId,
        )
        return UpdateWorkspaceResult(
            workspaceId = requireNotNull(savedWorkspace.id) { "저장된 워크스페이스 ID가 없습니다." },
            name = savedWorkspace.name,
            description = savedWorkspace.description,
        )
    }
}
