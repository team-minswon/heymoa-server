package com.heymoa.workspace.application

import com.heymoa.shared.application.event.WorkspaceCreatedEvent
import com.heymoa.workspace.application.dto.CreateWorkspaceCommand
import com.heymoa.workspace.application.dto.CreateWorkspaceResult
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CreateWorkspaceService(
    private val workspaceRepository: WorkspaceRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val eventPublisher: ApplicationEventPublisher,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(command: CreateWorkspaceCommand): CreateWorkspaceResult {
        val workspace = workspaceRepository.save(Workspace.create(command.name, command.description))
        val workspaceId = requireNotNull(workspace.id) { "저장된 워크스페이스 ID가 없습니다." }
        val role = WorkspaceMemberRole.ADMIN
        workspaceMemberRepository.save(
            WorkspaceMember.create(
                workspaceId = workspaceId,
                userId = command.userId,
                role = role,
            ),
        )
        eventPublisher.publishEvent(WorkspaceCreatedEvent(workspaceId))
        log.info("워크스페이스 생성 완료: userId={}, workspaceId={}", command.userId, workspaceId)
        return CreateWorkspaceResult(
            workspaceId = workspaceId,
            name = workspace.name,
            description = workspace.description,
            role = role,
        )
    }
}
