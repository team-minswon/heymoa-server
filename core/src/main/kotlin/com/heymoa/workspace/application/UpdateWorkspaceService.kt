package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.UpdateWorkspaceCommand
import com.heymoa.workspace.application.dto.UpdateWorkspaceResult
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class UpdateWorkspaceService(
    private val workspaceRepository: WorkspaceRepository,
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceMemberChangeHandler: WorkspaceMemberChangeHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * **잠그고 읽는다.** Hibernate 는 수정할 때 모든 열을 쓴다. 잠그지 않고 읽으면, 읽은 뒤 커밋된 외부 에이전트 끄기(APP-939)를
     * 읽은 값으로 덮어 다시 켠다.
     */
    @Transactional
    operator fun invoke(command: UpdateWorkspaceCommand): UpdateWorkspaceResult {
        val workspace = workspaceMemberChangeHandler.lock(command.workspaceId)
        workspaceAccessHandler.requireAdmin(command.workspaceId, command.userId)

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
